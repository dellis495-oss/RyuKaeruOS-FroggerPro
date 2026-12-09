#!/usr/bin/env bash
# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: GPL-3.0-only
# Host unit test runner for KaeruKeyboard Android-free core Kotlin package.
set -euo pipefail

DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
ROOT="${ANDROID_ROOT:-$(cd "$DIR/../../../../.." && pwd)}"
KOTLINC="$ROOT/external/kotlinc/bin/kotlinc"
STDLIB="$ROOT/external/kotlinc/lib/kotlin-stdlib.jar"
OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT

"$KOTLINC" -d "$OUT" "$DIR"/core/src/org/froggerpro/keyboard/core/*.kt "$DIR"/core/test/*.kt

failed=0
for tf in "$DIR"/core/test/*Test.kt; do
    base="$(basename "$tf" .kt)"
    cls="org.froggerpro.keyboard.core.${base}Kt"
    if java -cp "$OUT:$STDLIB" "$cls"; then
        echo "PASS $base"
    else
        echo "FAIL $base"
        failed=1
    fi
done
exit "$failed"
