#!/usr/bin/env bash
# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: GPL-3.0-only
# Host unit test runner for KaeruPass pure-Kotlin core package.
set -euo pipefail

DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
ROOT="${ANDROID_ROOT:-$(cd "$DIR/../../../../.." && pwd)}"
KOTLINC="$ROOT/external/kotlinc/bin/kotlinc"
STDLIB="$ROOT/external/kotlinc/lib/kotlin-stdlib.jar"
OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT

"$KOTLINC" -d "$OUT" "$DIR/../KaeruCommon/src/org/froggerpro/common/YubiKeyAccess.kt" "$DIR/../KaeruCommon/src/org/froggerpro/common/KaeruDuressEnvelope.kt" "$DIR"/core/src/org/froggerpro/pass/core/*.kt "$DIR"/core/test/*.kt

failed=0
for tf in "$DIR"/core/test/*Test.kt; do
    base="$(basename "$tf" .kt)"
    cls="org.froggerpro.pass.core.${base}Kt"
    if java -Dpass.data="$DIR/core/test/data" -cp "$OUT:$STDLIB" "$cls"; then
        echo "PASS $base"
    else
        echo "FAIL $base"
        failed=1
    fi
done
exit "$failed"
