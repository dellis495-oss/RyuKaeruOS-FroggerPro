#!/usr/bin/env bash
# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: GPL-3.0-only
# Host unit test runner for KaeruLauncher Android-free core Kotlin package.
set -euo pipefail

DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# Tree root: $ANDROID_ROOT, else the nearest ancestor (of this dir, or of the main
# checkout when run from a git worktree) that has external/kotlinc.
find_root() {
    local d="$1"
    while [ -n "$d" ] && [ "$d" != "/" ]; do
        [ -x "$d/external/kotlinc/bin/kotlinc" ] && { echo "$d"; return 0; }
        d="$(dirname "$d")"
    done
    return 1
}
COMMON="$(git -C "$DIR" rev-parse --path-format=absolute --git-common-dir 2>/dev/null || true)"
ROOT="${ANDROID_ROOT:-$(find_root "$DIR" || { [ -n "$COMMON" ] && find_root "$(dirname "$COMMON")"; } || true)}"
[ -n "$ROOT" ] || { echo "external/kotlinc not found; set ANDROID_ROOT" >&2; exit 1; }
KOTLINC="$ROOT/external/kotlinc/bin/kotlinc"
STDLIB="$ROOT/external/kotlinc/lib/kotlin-stdlib.jar"
OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT

"$KOTLINC" -d "$OUT" $(find "$DIR/core/src" -name "*.kt") "$DIR"/core/test/*.kt

failed=0
for tf in "$DIR"/core/test/*Test.kt; do
    base="$(basename "$tf" .kt)"
    cls="org.froggerpro.launcher.core.${base}Kt"
    if java -cp "$OUT:$STDLIB" "$cls"; then
        echo "PASS $base"
    else
        echo "FAIL $base"
        failed=1
    fi
done
exit "$failed"
