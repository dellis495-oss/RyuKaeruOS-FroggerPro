# SPDX-License-Identifier: Apache-2.0
# Current platform integration. Keep provider-only modules out of the hardware product.
$(call inherit-product, vendor/lineage/config/common_full_phone.mk)
PRODUCT_PACKAGES += FroggerLineageOverlay FroggerLineageSettingsProviderOverlay FroggerLineagePartsOverlay FroggerUpdaterOverlay
