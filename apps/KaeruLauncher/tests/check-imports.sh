#!/usr/bin/env bash
# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: GPL-3.0-only
# Kaeru modules must not import forked Launcher3 code; only launcher3/src_kaeru adapters may.
# Also lists every `// KAERU:` hook in forked files for review.
set -uo pipefail
DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
dirs=()
for d in "$DIR"/core "$DIR"/kaeru-*; do [ -d "$d" ] && dirs+=("$d"); done
bad="$(grep -rnE '^import (com\.android\.launcher3|com\.android\.quickstep)' "${dirs[@]}" --include=*.kt --include=*.java)"
if [ -n "$bad" ]; then echo "FAIL Launcher3 imports in Kaeru modules:"; echo "$bad"; exit 1; fi
echo "ok   no Launcher3 imports in Kaeru modules"
echo "KAERU hooks in forked code:"
grep -rn "KAERU:" "$DIR/launcher3/src" "$DIR/launcher3/quickstep" "$DIR/launcher3/res" 2>/dev/null | sed "s|$DIR/||" || true
echo "PASS check-imports"
