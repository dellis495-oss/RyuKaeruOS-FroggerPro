# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: Apache-2.0

# Enable Lineage BoardConfig exports even when invoked without breakfast.
LINEAGE_BUILD := FroggerPro

# Official Ryū KaeruOS `user` builds default to RELEASE (removes the UNOFFICIAL tag from
# ro.lineage.releasetype and ro.lineage.version). `userdebug`/`eng` builds stay UNOFFICIAL
# unless RELEASE_TYPE is explicitly set in the environment.
ifndef LINEAGE_BUILDTYPE
ifndef RELEASE_TYPE
ifeq ($(TARGET_BUILD_VARIANT),user)
    LINEAGE_BUILDTYPE := RELEASE
endif
endif
endif

# Ryū KaeruOS tag for non-RELEASE (userdebug/eng) builds:
# 24.0-<date>-UNOFFICIAL-RyuKaeruOS-FroggerPro
TARGET_UNOFFICIAL_BUILD_ID := RyuKaeruOS

# GApps build selector (shared with BoardConfig.mk): none | sideload | gms | sandboxed.
# Must run before common_full_phone.mk so vendor/lineage/config/partner_gms.mk sees WITH_GMS.
FROGGER_GAPPS ?= none
ifeq ($(FROGGER_GAPPS),gms)
WITH_GMS := true
endif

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

# Build our own protected VM firmware: vbmeta then carries a hash descriptor for pvmfw, and
# BoardConfig.mk lists pvmfw in AB_OTA_PARTITIONS so the OTA / flash-lineage.sh write it.
# On 2026-11-26 shipping stock pvmfw instead (PRODUCT_BUILD_PVMFW_IMAGE := false, commit
# 3c3c4c3) left a self-signed vbmeta without a pvmfw descriptor next to Nothing's pvmfw, and
# ABL rejected every boot of the slot within seconds (normal, recovery and `fastboot boot`).
# The 2026-11-25 build (own pvmfw, vbmeta covering it) boots on the same firmware.
PRODUCT_BUILD_PVMFW_IMAGE := true

# Ryū KaeruOS version and package name: RyuKaeruOS-<version>-<date>-FroggerPro.zip
# (patches/0014-lineage-bacon-rom-package-name.patch). Recursive "=" so the build date
# from vendor/lineage/config/version.mk is filled in when the package is named.
KAERU_VERSION := 1.0
TARGET_ROM_PACKAGE_NAME = RyuKaeruOS-$(KAERU_VERSION)-$(LINEAGE_BUILD_DATE)-$(LINEAGE_BUILD)
PRODUCT_SYSTEM_PROPERTIES += \
    ro.kaeru.name=RyuKaeruOS \
    ro.kaeru.version=$(KAERU_VERSION) \
    ro.kaeru.base=LineageOS \
    ro.kaeru.org=ReapinOnline \
    ro.kaeru.maintainer=Reaps \
    ro.kaeru.website=https://reapingonline.org \
    ro.lineagelegal.url=https://reapingonline.org
