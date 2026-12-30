#!/usr/bin/env bash
# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: GPL-3.0-only
# Runs RyuHeart's plain Kotlin tests (no Android calls) on this computer, without a phone.
# Needs a finished `JAVA_OPTS=-Xmx8g frogger-build/typecheck-app.sh RyuHeart RyuHeart` for the current source.
# Usage: run-host-tests.sh [TestClass...]
set -euo pipefail
here=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
ROOT=$(cd -- "$here/../../../../../.." && pwd)
app=$ROOT/out/typecheck/RyuHeart common=$ROOT/out/typecheck/common
im=$ROOT/out/soong/.intermediates
junit=$im/external/junit/junit/linux_glibc_common/javac/junit.jar
hamcrest=$(find "$im/external/hamcrest" -path '*linux_glibc_common/javac/*.jar' 2>/dev/null | paste -sd:)
if [ -d "$ROOT/prebuilts/jdk/jdk21/linux-x86" ]; then export JAVA_HOME=$ROOT/prebuilts/jdk/jdk21/linux-x86; fi
[ -d "$app/org" ] && [ -f "$junit" ] || { echo "run typecheck-app.sh RyuHeart RyuHeart first"; exit 1; }
if [ -n "$(find "$here/../src" -name '*.kt' -newer "$app/META-INF" -print -quit)" ]; then
    echo "source changed since the last typecheck: run typecheck-app.sh RyuHeart RyuHeart again"; exit 1
fi
[ $# -gt 0 ] || set -- TakeoverTest LinuxSwitchTest AddonRulesTest
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
names=()
for t in "$@"; do
    sed '/AndroidJUnit4/d;/org.junit.runner.RunWith/d' "$here/src/org/froggerpro/ryuheart/$t.kt" > "$work/$t.kt"
    names+=("org.froggerpro.ryuheart.$t")
done
libs=$(tr ' ' '\n' < "$im/device/nothing/FroggerPro/apps/RyuHeart/RyuHeart/android_common/kotlinc/classpath.rsp" | grep -v '^$' | grep -v kaeru-common.jar | sed "s|^|$ROOT/|" | paste -sd:)
"$ROOT/external/kotlinc/bin/kotlinc" -nowarn -no-stdlib -no-jdk -jvm-target 21 -Xfriend-paths="$app" \
    -cp "$app:$common:$junit:$libs" -d "$work/out" "$work"/*.kt
"$JAVA_HOME/bin/java" -cp "$work/out:$app:$common:$junit:$hamcrest:$ROOT/external/kotlinc/lib/kotlin-stdlib.jar:$libs" org.junit.runner.JUnitCore "${names[@]}"
