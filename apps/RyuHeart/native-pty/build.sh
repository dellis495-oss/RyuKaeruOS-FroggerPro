#!/usr/bin/env bash
# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: GPL-3.0-only
# Tests ryupty on the PC, then builds ../prebuilt-adb/arm64-v8a/libryupty.so for the phone.
# It is a program; the name is what makes Android install it with the app.
#   build.sh            test and program
#   build.sh --test     PC test only
# Needs one finished platform build (out/soong/ndk/sysroot).
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
root=$(cd "$here/../../../../../.." && pwd)
clang=$root/prebuilts/clang/host/linux-x86/clang-r596125
work=$(mktemp -d); trap 'rm -rf "$work"' EXIT
warn=(-Wall -Wextra -Werror)
cc -O1 "${warn[@]}" -fsanitize=address,undefined "$here/ryupty.c" -o "$work/ryupty"
python3 -I "$here/test/ryupty_test.py" "$work/ryupty"
[ "${1:-}" != --test ] || exit 0

sys=$root/out/soong/ndk/sysroot
# The program start files of Android 12, which also serve older versions.
crt=$root/out/soong/.intermediates/bionic/libc
libs=$sys/usr/lib/aarch64-linux-android/26
[ -e "$libs/libc.so" ] || { echo "No NDK sysroot: build the platform once first" >&2; exit 1; }
out=$here/../prebuilt-adb/arm64-v8a/libryupty.so
"$clang/bin/clang" --target=aarch64-linux-android26 "--sysroot=$sys" -O2 "${warn[@]}" -fPIE -pie \
    -fstack-protector-strong -D_FORTIFY_SOURCE=2 -mbranch-protection=standard "-ffile-prefix-map=$root=." \
    -fuse-ld=lld -nostdlib -L "$libs" "$crt/crtbegin_dynamic/android_arm64_armv8-a_apex31/crtbegin_dynamic.o" "$here/ryupty.c" \
    "$(ls "$clang"/lib/clang/*/lib/linux/libclang_rt.builtins-aarch64-android.a)" -lc "$crt/crtend_android/android_arm64_armv8-a_apex31/crtend_android.o" \
    -Wl,-z,max-page-size=16384 -Wl,-z,relro -Wl,-z,now -Wl,--no-undefined -Wl,--strip-all -Wl,--build-id=sha1 \
    -o "$out"
"$clang/bin/llvm-readelf" -dl "$out" | grep -E 'NEEDED|interpreter|BTI'
sha256sum "$out"
ls -l "$out"
