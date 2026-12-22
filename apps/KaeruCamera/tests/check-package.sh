#!/usr/bin/env bash
# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: GPL-3.0-only
# Static isolation checks for KaeruCamera: zero INTERNET / network / location permissions.
set -euo pipefail

DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
MANIFEST="$DIR/AndroidManifest.xml"

for forbidden in \
    "android.permission.INTERNET" \
    "android.permission.ACCESS_NETWORK_STATE" \
    "android.permission.ACCESS_FINE_LOCATION" \
    "android.permission.ACCESS_COARSE_LOCATION"; do
    if grep -q "$forbidden" "$MANIFEST"; then
        echo "FAIL: forbidden permission $forbidden in $MANIFEST"
        exit 1
    fi
done

if grep -qE "java\.net\.HttpURLConnection|java\.net\.Socket|okhttp" "$DIR"/src/org/froggerpro/camera/*.kt "$DIR"/core/src/org/froggerpro/camera/core/*.kt; then
    echo "FAIL: forbidden network API in KaeruCamera source"
    exit 1
fi

echo "PASS: KaeruCamera static isolation checks"
