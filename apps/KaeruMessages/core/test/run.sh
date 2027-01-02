#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-only
# Tests the messages core on this computer, without a phone. Android's own MMS reader and writer check ours.
set -euo pipefail
here=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd); apps=$here/../../..; root=$apps/../../../..
java=$root/prebuilts/jdk/jdk21/linux-x86; export JAVA_HOME=$java
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
pdu=$root/frameworks/base/telephony/common/com/google/android/mms
mapfile -t theirs < <(find "$pdu/pdu" "$pdu/ContentType.java" "$pdu/InvalidHeaderValueException.java" "$pdu/MmsException.java" -name '*.java' ! -name PduPersister.java)
mkdir "$work/c"
"$java/bin/javac" -nowarn -encoding UTF-8 -d "$work/c" "${theirs[@]}" $(find "$here/stubs" -name '*.java') 2>"$work/log" || { cat "$work/log"; exit 1; }
"$root/external/kotlinc/bin/kotlinc" -nowarn -jvm-target 21 -cp "$work/c" -d "$work/t.jar" "$here/../src" "$here"/*.kt
"$java/bin/java" -cp "$work/t.jar:$work/c:$root/external/kotlinc/lib/kotlin-stdlib.jar" org.froggerpro.messages.core.MessagesCoreTestKt
