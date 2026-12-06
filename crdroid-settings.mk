# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: Apache-2.0
PRODUCT_PACKAGES += \
    GlyphBridge \
    KaeruGlyph \
    vendor.nukisystems.nanoglyph-V1-ndk \
    vendor.nukisystems.nanoglyph.matrix-service

PRODUCT_PACKAGES += \
    libstfaceunlockppl \
    android.hardware.biometrics.face-service.noth
PRODUCT_COPY_FILES += \
    device/nothing/FroggerPro/prebuilts/crdroid/face/license.lic:$(TARGET_COPY_OUT_VENDOR)/etc/license.lic
