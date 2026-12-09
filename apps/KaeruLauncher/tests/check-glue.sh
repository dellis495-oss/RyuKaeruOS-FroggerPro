#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-only
# Static checks for Kaeru glue code no host test compiles: library manifests, escaped "$" in
# Kotlin strings, and Java calls into Kotlin objects that need @JvmStatic.
set -u
cd "$(dirname "$0")/.."
fail=0

# 1. Every android_library in Android.bp names a manifest or package_name.
awk '/^android_library \{/{inlib=1; name=""; ok=0} inlib && /name:/{name=$2} inlib && /(manifest|package_name):/{ok=1}
     inlib && /^\}/{ if(!ok) print "android_library " name " has no manifest/package_name"; inlib=0 }' Android.bp > /tmp/kaeru-glue.$$
if [ -s /tmp/kaeru-glue.$$ ]; then cat /tmp/kaeru-glue.$$; fail=1; fi
for m in $(grep -o 'manifest: "[^"]*"' Android.bp | cut -d'"' -f2); do [ -f "$m" ] || { echo "missing manifest $m"; fail=1; }; done
rm -f /tmp/kaeru-glue.$$

# 2. No backslash-escaped "$" in Kaeru Kotlin sources (a shell/python escaping slip).
if grep -rn '\\\$' --include=*.kt kaeru-*/src launcher3/src_kaeru core/src; then echo "escaped \$ in Kotlin source"; fail=1; fi

# 3. Java → org.froggerpro Kotlin object calls must hit @JvmStatic functions.
grep -rhoE 'org\.froggerpro\.launcher\.[a-z.]+\.[A-Z][A-Za-z]*\.[a-z][A-Za-z]*\(' --include=*.java launcher3 | sort -u |
while read -r call; do
  cls=$(echo "$call" | sed -E 's/\.[a-z][A-Za-z]*\($//'); fn=$(echo "$call" | sed -E 's/.*\.([a-z][A-Za-z]*)\($/\1/')
  file=$(grep -rl "^\(object\|class\) ${cls##*.}\b" --include=*.kt kaeru-* launcher3/src_kaeru | head -1)
  [ -z "$file" ] && continue
  grep -B2 "fun $fn(" "$file" | grep -q "@JvmStatic" || { echo "$call: $fn in $file is not @JvmStatic"; exit 1; }
done || fail=1

[ $fail = 0 ] && echo "PASS check-glue" || { echo "FAIL check-glue"; exit 1; }
