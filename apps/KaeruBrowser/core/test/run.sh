#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-only
# Tests the browser core on this computer, without a phone.
set -euo pipefail
here=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd); apps=$here/../../..; root=$apps/../../../..
java=$root/prebuilts/jdk/jdk21/linux-x86; export JAVA_HOME=$java
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
"$root/external/kotlinc/bin/kotlinc" -nowarn -jvm-target 21 -d "$work/t.jar" \
    "$here/../src" "$here"/*.kt
"$java/bin/java" -cp "$work/t.jar:$root/external/kotlinc/lib/kotlin-stdlib.jar" org.froggerpro.browser.core.BrowserCoreTestKt
