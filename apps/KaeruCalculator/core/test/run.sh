#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-only
# Tests the calculator core on this computer, without a phone.
set -euo pipefail
here=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd); apps=$here/../../..; root=$apps/../../../..
common=$apps/KaeruCommon/src/org/froggerpro/common
java=$root/prebuilts/jdk/jdk21/linux-x86; export JAVA_HOME=$java
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
"$root/external/kotlinc/bin/kotlinc" -nowarn -jvm-target 21 -cp "$root/prebuilts/sdk/current/public/android.jar" -d "$work/t.jar" \
    "$here/../src" "$here"/*.kt "$common/KaeruDuressEnvelope.kt" "$common/YubiKeyAccess.kt"
"$java/bin/java" -cp "$work/t.jar:$root/external/kotlinc/lib/kotlin-stdlib.jar" org.froggerpro.calculator.core.CalculatorCoreTestKt
