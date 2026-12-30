#!/usr/bin/env bash
# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: GPL-3.0-only
# Static isolation checks for KaeruSDR: only the network access rtl_tcp needs, used in one file; no HTTP.
set -euo pipefail

DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
MANIFEST="$DIR/AndroidManifest.xml"

for forbidden in \
    "android.permission.ACCESS_NETWORK_STATE" \
    "android.permission.ACCESS_FINE_LOCATION" \
    "android.permission.ACCESS_COARSE_LOCATION" \
    "android.permission.READ_CONTACTS"; do
    if grep -q "$forbidden" "$MANIFEST"; then
        echo "FAIL: forbidden permission $forbidden in $MANIFEST"
        exit 1
    fi
done

if grep -qE "java\.net\.HttpURLConnection|okhttp" "$DIR"/src/org/froggerpro/sdr/*.kt "$DIR"/core/src/org/froggerpro/sdr/core/*.kt; then
    echo "FAIL: forbidden network API in KaeruSDR source"
    exit 1
fi

others=$(grep -rlE "java\.net\.(Server|Datagram)?Socket\b|java\.net\.URL\b|SocketChannel|WebView" "$DIR/src" "$DIR/core/src" | grep -v '/RtlTcpSource\.kt$' || true)
if [ -n "$others" ]; then
    echo "FAIL: network code outside RtlTcpSource.kt: $others"
    exit 1
fi

echo "PASS: KaeruSDR static isolation checks"
