#!/usr/bin/env bash
# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: GPL-3.0-only
# Static isolation checks for KaeruDrop: LAN/USB-NCM TCP only, ZERO cloud/HTTP clients.
set -euo pipefail

DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
MANIFEST="$DIR/AndroidManifest.xml"

for forbidden in \
    "android.permission.ACCESS_FINE_LOCATION" \
    "android.permission.READ_CONTACTS" \
    "android.permission.RECORD_AUDIO"; do
    if grep -q "$forbidden" "$MANIFEST"; then
        echo "FAIL: forbidden permission $forbidden in $MANIFEST"
        exit 1
    fi
done

if grep -qE "java\.net\.HttpURLConnection|okhttp|Retrofit|https://" "$DIR"/src/org/froggerpro/drop/*.kt "$DIR"/core/src/org/froggerpro/drop/core/*.kt; then
    echo "FAIL: forbidden cloud/HTTP API in KaeruDrop source"
    exit 1
fi

echo "PASS: KaeruDrop static isolation checks"
