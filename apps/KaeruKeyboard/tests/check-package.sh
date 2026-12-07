#!/usr/bin/env bash
# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: GPL-3.0-only
# Static verification for KaeruKeyboard packaging, permissions, and zero-network invariants.
set -euo pipefail

DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
MANIFEST="$DIR/AndroidManifest.xml"
BP="$DIR/Android.bp"
DEVICE_MK="$DIR/../../device.mk"

fail() { echo "FAIL: $*" >&2; exit 1; }

[ -f "$MANIFEST" ] || fail "Missing $MANIFEST"
[ -f "$BP" ] || fail "Missing $BP"
[ -f "$DEVICE_MK" ] || fail "Missing $DEVICE_MK"

grep -q 'package="org.froggerpro.keyboard"' "$MANIFEST" || fail "Manifest package must be org.froggerpro.keyboard"

for perm in \
    android.permission.INTERNET \
    android.permission.ACCESS_NETWORK_STATE \
    android.permission.DOWNLOAD_WITHOUT_NOTIFICATION \
    android.permission.GET_ACCOUNTS \
    android.permission.USE_CREDENTIALS \
    android.permission.READ_SYNC_SETTINGS \
    android.permission.READ_SYNC_STATS \
    android.permission.WRITE_SYNC_SETTINGS \
    android.permission.WRITE_EXTERNAL_STORAGE; do
    if grep -q "$perm" "$MANIFEST"; then
        fail "Forbidden permission present in manifest: $perm"
    fi
done

grep -q 'org.froggerpro.permission.KAERU_BRIDGE' "$MANIFEST" || fail "Manifest missing KAERU_BRIDGE uses-permission"

grep -q 'overrides: \["LatinIME"\]' "$BP" || fail "Android.bp missing overrides: [\"LatinIME\"]"
grep -q 'jni_libs: \["libjni_latinime"\]' "$BP" || fail "Android.bp missing jni_libs: [\"libjni_latinime\"]"
if grep -q 'certificate:.*"shared"' "$BP"; then
    fail "Android.bp must not use shared certificate"
fi

if grep -rq "BlockingHttpClient\|HttpUrlConnectionBuilder" "$DIR/src"; then
    fail "Network HTTP client references still present in src/"
fi

grep -q 'KaeruKeyboard' "$DEVICE_MK" || fail "device.mk does not list KaeruKeyboard"

echo "PASS: KaeruKeyboard static package checks"
