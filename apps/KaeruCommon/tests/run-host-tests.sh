#!/usr/bin/env bash
# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: GPL-3.0-only
# Host unit test runner for the Android-free Kotlin in KaeruCommon: bridge-core, and the suite
# routing and chart summaries of kaeru-common.
set -euo pipefail

DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
ROOT="${ANDROID_ROOT:-$(cd "$DIR/../../../../.." && pwd)}"
KOTLINC="$ROOT/external/kotlinc/bin/kotlinc"
STDLIB="$ROOT/external/kotlinc/lib/kotlin-stdlib.jar"
OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT

"$KOTLINC" -d "$OUT" "$DIR"/bridge-core/src/org/froggerpro/common/bridge/*.kt "$DIR"/bridge-core/test/*.kt

failed=0
for tf in "$DIR"/bridge-core/test/*Test.kt; do
    base="$(basename "$tf" .kt)"
    cls="org.froggerpro.common.bridge.${base}Kt"
    if java -cp "$OUT:$STDLIB" "$cls"; then
        echo "PASS $base"
    else
        echo "FAIL $base"
        failed=1
    fi
done

SUITE="$DIR/src/org/froggerpro/common"
"$KOTLINC" -d "$OUT" "$SUITE/SuiteRoutes.kt" "$SUITE/ChartText.kt" "$DIR"/suite-test/*.kt
if java -cp "$OUT:$STDLIB" org.froggerpro.common.SuiteRoutesTestKt; then
    echo "PASS SuiteRoutesTest"
else
    echo "FAIL SuiteRoutesTest"
    failed=1
fi
exit "$failed"
