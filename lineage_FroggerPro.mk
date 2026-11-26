# SPDX-License-Identifier: Apache-2.0

$(call inherit-product, $(SRC_TARGET_DIR)/product/core_64_bit_only.mk)
$(call inherit-product, $(SRC_TARGET_DIR)/product/full_base_telephony.mk)
$(call inherit-product, vendor/lineage/config/common_full_phone.mk)
$(call inherit-product, device/nothing/FroggerPro/device.mk)

PRODUCT_NAME := lineage_FroggerPro
PRODUCT_DEVICE := FroggerPro
PRODUCT_BRAND := Nothing
# Must match stock ro.product.model: Morpho EIS (libmorpho_video_stabilizer) and
# Nothing camera libs are licensed to A069P and trap (SIGILL) on any other model,
# killing the whole QTI camera provider.
PRODUCT_MODEL := A069P
PRODUCT_MANUFACTURER := Nothing

# pvmfw comes from stock firmware (proprietary-firmware.txt), like stock Nothing OS. Building
# AOSP's pvmfw only put a hash descriptor into vbmeta for an image that was never flashed
# (it was dropped from AB_OTA_PARTITIONS), which would fail verification on a relocked bootloader.
PRODUCT_BUILD_PVMFW_IMAGE := false

# Enable Lineage BoardConfig exports even when invoked without breakfast.
LINEAGE_BUILD := FroggerPro

# Ryū KaeruOS in the base version string (Settings > About phone, ro.lineage.version):
# 24.0-<date>-UNOFFICIAL-RyuKaeruOS-FroggerPro
TARGET_UNOFFICIAL_BUILD_ID := RyuKaeruOS

# Ryū KaeruOS version and package name: RyuKaeruOS-<version>-<date>-FroggerPro.zip
# (patches/0014-lineage-bacon-rom-package-name.patch). Recursive "=" so the build date
# from vendor/lineage/config/version.mk is filled in when the package is named.
KAERU_VERSION := 0.1
TARGET_ROM_PACKAGE_NAME = RyuKaeruOS-$(KAERU_VERSION)-$(LINEAGE_BUILD_DATE)-$(LINEAGE_BUILD)
PRODUCT_SYSTEM_PROPERTIES += \
    ro.kaeru.name=RyuKaeruOS \
    ro.kaeru.version=$(KAERU_VERSION) \
    ro.kaeru.base=LineageOS
