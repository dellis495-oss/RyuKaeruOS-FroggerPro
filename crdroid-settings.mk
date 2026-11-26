# GlyphBridge (com.nothing.thirdparty, the Glyph SDK bridge for third-party apps) is not
# installed: it runs as the system UID and exports GlyphService to every app without a
# permission. KaeruGlyph drives the Glyph LEDs itself.
PRODUCT_PACKAGES += \
    FroggerProPrivacy \
    KaeruGlyph \
    vendor.nukisystems.nanoglyph-V1-ndk \
    vendor.nukisystems.nanoglyph.matrix-service

PRODUCT_COPY_FILES += \
    device/nothing/FroggerPro/prebuilts/crdroid/privapp-permissions-FroggerProPrivacy.xml:$(TARGET_COPY_OUT_SYSTEM)/etc/permissions/privapp-permissions-FroggerProPrivacy.xml

PRODUCT_PACKAGES += \
    libstfaceunlockppl \
    android.hardware.biometrics.face-service.noth
PRODUCT_COPY_FILES += \
    device/nothing/FroggerPro/prebuilts/crdroid/face/license.lic:$(TARGET_COPY_OUT_VENDOR)/etc/license.lic
