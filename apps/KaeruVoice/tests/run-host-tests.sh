#!/usr/bin/env bash
# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: GPL-3.0-only
# Runs the plain Kotlin JUnit tests in core/test on this computer, without a phone.
set -euo pipefail

DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
ROOT="${ANDROID_ROOT:-$(cd "$DIR/../../../../.." && pwd)}"
LIBS="$ROOT/prebuilts/devtools/tools/lib/junit-4.12.jar:$ROOT/prebuilts/devtools/tools/lib/hamcrest-core-1.3.jar"
OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT

COMMON="$DIR/../KaeruCommon/src/org/froggerpro/common/KaeruCaseBundle.kt"
mapfile -t SOURCES < <(find "$DIR/core/src" "$DIR/core/test" -name '*.kt')
"$ROOT/external/kotlinc/bin/kotlinc" -nowarn -cp "$LIBS" -d "$OUT" "$COMMON" "${SOURCES[@]}"
mapfile -t TESTS < <(sed -n 's/^package //p' "$DIR"/core/test/*.kt | sort -u | while read -r pkg; do
    for f in "$DIR"/core/test/*Test.kt; do echo "$pkg.$(basename "$f" .kt)"; done
done)
java -cp "$OUT:$LIBS:$ROOT/external/kotlinc/lib/kotlin-stdlib.jar" org.junit.runner.JUnitCore "${TESTS[@]}"
