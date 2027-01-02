#!/usr/bin/env bash
# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: GPL-3.0-only
# Ryu Recovery tests on the PC. No phone, no ROM build. Usage: run-host-tests.sh [core|tools|ui|all]
set -euo pipefail
here=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
src=$(dirname -- "$here")
top=$(cd -- "$src/../../../../.." && pwd)
build=${RYU_TEST_BUILD:-${XDG_CACHE_HOME:-$HOME/.cache}/ryu-recovery-tests}
mkdir -p "$build"
gt=$top/external/googletest/googletest
CXX=${CXX:-g++} CC=${CC:-gcc}
flags=(-std=c++20 -O1 -g -Wall -Wextra -Werror -fsanitize=address,undefined -I"$src" -isystem "$gt/include")
export OTA_GUARD=$src/../../ota-guard/kaeru-ota-guard.sh
[ -f "$build/gtest.o" ] || "$CXX" -std=c++20 -O1 -I"$gt" -I"$gt/include" -c "$gt/src/gtest-all.cc" -o "$build/gtest.o"
[ -f "$build/gmain.o" ] || "$CXX" -std=c++20 -O1 -I"$gt/include" -c "$gt/src/gtest_main.cc" -o "$build/gmain.o"

core() {
    "$CXX" "${flags[@]}" "$src"/{slots,install_policy,preflight,recovery_text,rescue,rollback_guard,run_tool,settings}.cpp "$here"/{slots,install_policy,preflight,recovery_text,rescue,rollback_guard,run_tool,settings}_test.cpp \
        "$build"/{gtest,gmain}.o -lpthread -o "$build/core"
    "$build/core" --gtest_brief=1
}
# Small partitions signed with throwaway keys, laid out like the phone's.
avb_images() {
    local d=$build/avb a=$top/external/avb/avbtool.py k
    [ ! -f "$d/done" ] || return 0
    rm -rf "$d"; mkdir -p "$d"
    for k in key other; do
        openssl genrsa -out "$d/$k.pem" 2048 2>/dev/null
        python3 "$a" extract_public_key --key "$d/$k.pem" --output "$d/$k.bin"
    done
    head -c 200000 /dev/urandom > "$d/boot_a"; cp "$d/boot_a" "$d/boot_other"; head -c 90000 /dev/urandom > "$d/dtbo_a"
    python3 "$a" add_hash_footer --image "$d/boot_a" --partition_name boot --partition_size 1048576 --algorithm SHA256_RSA2048 --key "$d/key.pem"
    python3 "$a" add_hash_footer --image "$d/boot_other" --partition_name boot --partition_size 1048576 --algorithm SHA256_RSA2048 --key "$d/other.pem"
    python3 "$a" add_hash_footer --image "$d/dtbo_a" --partition_name dtbo --partition_size 1048576
    for k in "a 0" "off 2"; do
        python3 "$a" make_vbmeta_image --output "$d/vbmeta_${k% *}" --algorithm SHA256_RSA2048 --key "$d/key.pem" --flags "${k#* }" \
            --chain_partition "boot:1:$d/key.bin" --include_descriptors_from_image "$d/dtbo_a" --padding_size 65536
    done
    rm "$d"/*.pem; touch "$d/done"
}
tools() {
    local f avb=$top/external/avb objs=()
    avb_images
    for f in "$avb"/libavb/{avb_chain_partition_descriptor,avb_crc32,avb_crypto,avb_descriptor,avb_footer,avb_hash_descriptor,avb_mldsa,avb_rsa,avb_util,avb_vbmeta_image,avb_version,avb_sysdeps_posix}.c "$avb"/libavb/crypto/*.c; do
        objs+=("$build/avb-$(basename "$f").o")
        [ -f "${objs[-1]}" ] || "$CC" -O2 -w -DAVB_COMPILATION -I"$avb" -I"$avb/libavb" -I"$avb/libavb/crypto" -c "$f" -o "${objs[-1]}"
    done
    "$CXX" "${flags[@]}" -isystem "$avb" "$src"/{boot_backup,boot_check,console,rescue_bundle,rollback_guard,slots,sparse_flash,usb_drive,usb_install,hardware}.cpp "$here"/{tools,boot_backup,rescue_bundle,sparse_flash,usb_install}_test.cpp "${objs[@]}" \
        "$build"/{gtest,gmain}.o -lcrypto -lpthread -o "$build/tools"
    RYU_AVB=$build/avb "$build/tools" --gtest_brief=1
}
# LVGL is compiled once per version and setting, without our strict warnings.
lvgl() {
    local v=$src/third_party/lvgl key out
    key=$(cat "$src/lv_conf.h" "$v/README.ryu" "$here/run-host-tests.sh" | sha256sum | cut -c1-16)
    out=$build/lvgl-$key.a
    lvgl_lib=$out
    [ ! -f "$out" ] || return 0
    rm -rf "$build/lv" "$build"/lvgl-*.a; mkdir -p "$build/lv"
    (cd "$v" && find src -name '*.c' -print0 | xargs -0 -P "$(nproc)" -I{} sh -c \
        '"$0" -O2 -g -w -DLV_CONF_INCLUDE_SIMPLE -I"$1" -I. -c "$3" -o "$2/lv/$(echo "$3" | tr / _).o"' "$CC" "$src" "$build" {})
    ar rcs "$out.tmp" "$build"/lv/*.o; mv "$out.tmp" "$out"
}
# Many screen tests wait for real time (a 3 s hold), so run them side by side. Every test runs once.
shards() {
    local n=6 i pids=() bad=0
    for ((i = 0; i < n; i++)); do
        GTEST_TOTAL_SHARDS=$n GTEST_SHARD_INDEX=$i RYU_RES=$src/res timeout 60 "$1" > "$1.$i.log" 2>&1 & pids+=($!)
    done
    for ((i = 0; i < n; i++)); do
        wait "${pids[i]}" || { bad=1; grep -vE "^\[ +OK|^\[-+" "$1.$i.log"; }
    done
    cat "$1".*.log | awk -v name="${1##*/}" '/PASSED/ {n += $4} END {print name ": " n " tests passed"}'
    return "$bad"
}
ui() {
    lvgl
    local f objs=() pids=()
    for f in "$src"/{display,touch_reader,screens,settings,shell}.cpp "$here"/{display,screens,shell}_test.cpp; do
        objs+=("$build/$(basename "$f").o")
        [ -z "$(find "$src" "$here" -maxdepth 1 \( -name '*.h' -o -name "${f##*/}" -o -name run-host-tests.sh \) -newer "${objs[-1]}" 2>&1)" ] && continue
        "$CXX" "${flags[@]}" -DLV_CONF_INCLUDE_SIMPLE -isystem "$src/third_party/lvgl" -c "$f" -o "${objs[-1]}" & pids+=($!)
    done
    for f in "${pids[@]}"; do wait "$f"; done
    "$CXX" "${flags[@]}" "${objs[@]}" "$lvgl_lib" "$build"/{gtest,gmain}.o -lpng -lpthread -lm -o "$build/ui"
    shards "$build/ui"
}
case ${1:-all} in
    core) core ;;
    tools) tools ;;
    ui) ui ;;
    all) core; tools; ui ;;
    *) echo "usage: $0 [core|tools|ui|all]" >&2; exit 2 ;;
esac
