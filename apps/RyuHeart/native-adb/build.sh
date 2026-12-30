#!/usr/bin/env bash
# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: GPL-3.0-only
# Builds ../prebuilt-adb/arm64-v8a/libryuadb.so from this folder and the tree's BoringSSL, and
# runs the PC test. Prebuilt because the platform does not let apps link libcrypto_static.
#   build.sh            library and test
#   build.sh --test     PC test only
# Needs one finished platform build (out/soong/ndk/sysroot).
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
root=$(cd "$here/../../../../../.." && pwd)
ssl=$root/external/boringssl
adb=$root/packages/modules/adb
clang=$root/prebuilts/clang/host/linux-x86/clang-r596125
work=${RYUADB_WORK:-$(mktemp -d)}
[ -n "${RYUADB_WORK:-}" ] || trap 'rm -rf "$work"' EXIT
jobs=$(( $(nproc) > 8 ? 8 : $(nproc) ))

# The portable C++ lists only: no assembly, so one set of sources serves the phone and the PC.
mapfile -t sources < <(python3 - "$ssl/sources.bp" <<'P'
import re, sys
text = open(sys.argv[1]).read()
for name in ("libcrypto_sources", "libcrypto_bcm_sources", "libssl_sources"):
    block = text[text.index(f'name: "{name}"'):]
    print("\n".join(re.findall(r'"(src/[^"]+\.cc)"', block[:block.index("]")])))
P
)
[ "${#sources[@]}" -gt 200 ] || { echo "BoringSSL source list not understood" >&2; exit 1; }

common=(-std=c++20 -O2 -fPIC -fvisibility=hidden -ffunction-sections -fdata-sections
        -fstack-protector-strong -D_FORTIFY_SOURCE=2 -DOPENSSL_NO_ASM -DOPENSSL_SMALL
        -I "$ssl/src/include" "-ffile-prefix-map=$root=.")

compile_ssl() { # outdir, compiler...
    local out=$1; shift
    mkdir -p "$out"
    printf '%s\n' "${sources[@]}" | xargs -P "$jobs" -I{} sh -c '
        out=$1; ssl=$2; src=$3; shift 3
        obj=$out/$(printf %s "$src" | tr / _).o
        [ -e "$obj" ] || "$@" -DBORINGSSL_IMPLEMENTATION -w -c "$ssl/$src" -o "$obj"' _ "$out" "$ssl" {} "$@"
}

host=("$clang/bin/clang++" "${common[@]}")
compile_ssl "$work/host" "${host[@]}"
rm -f "$work/host.a"; "$clang/bin/llvm-ar" qc "$work/host.a" "$work"/host/*.o
"${host[@]}" -Wall -Wextra -Werror -c "$here/ryuadb.cpp" -o "$work/ryuadb.host.o"
"${host[@]}" -w -I "$here/test/shim" -I "$adb/pairing_auth/include" \
    -I "$root/system/core/libcrypto_utils/include" "-D__INTRODUCED_IN(x)=" \
    "$here/test/ryuadb_test.cpp" "$adb/pairing_auth/pairing_auth.cpp" "$adb/pairing_auth/aes_128_gcm.cpp" \
    "$root/system/core/libcrypto_utils/android_pubkey.cpp" "$work/ryuadb.host.o" "$work/host.a" \
    -lpthread -o "$work/ryuadb_test"
"$work/ryuadb_test"
[ "${1:-}" != --test ] || exit 0

sys=$root/out/soong/ndk/sysroot
cxx=$clang/android_libc++/ndk/aarch64
libs=$sys/usr/lib/aarch64-linux-android/26
[ -e "$libs/libc.so" ] || { echo "No NDK sysroot: build the platform once first" >&2; exit 1; }
arm=("$clang/bin/clang++" --target=aarch64-linux-android26 "--sysroot=$sys" "${common[@]}"
     -nostdinc++ -isystem "$cxx/include/c++/v1" -isystem "$clang/include/c++/v1" -mbranch-protection=standard)
compile_ssl "$work/arm64" "${arm[@]}"
rm -f "$work/arm64.a"; "$clang/bin/llvm-ar" qc "$work/arm64.a" "$work"/arm64/*.o
for f in ryuadb ryuadb_jni; do
    "${arm[@]}" -Wall -Wextra -Werror -c "$here/$f.cpp" -o "$work/$f.o"
done
out=$here/../prebuilt-adb/arm64-v8a
mkdir -p "$out"
"$clang/bin/clang++" --target=aarch64-linux-android26 "--sysroot=$sys" -fuse-ld=lld -shared -nostdlib \
    -L "$libs" -o "$out/libryuadb.so" "$work/ryuadb.o" "$work/ryuadb_jni.o" "$work/arm64.a" \
    "$cxx/lib/libc++_static.a" "$cxx/lib/libc++abi.a" \
    "$(ls "$clang"/lib/clang/*/lib/linux/aarch64/libunwind.a)" \
    "$(ls "$clang"/lib/clang/*/lib/linux/libclang_rt.builtins-aarch64-android.a)" -lc -lm -ldl \
    -Wl,-soname,libryuadb.so -Wl,--gc-sections -Wl,--exclude-libs,ALL -Wl,-z,max-page-size=16384 \
    -Wl,-z,relro -Wl,-z,now -Wl,--no-undefined -Wl,--strip-all -Wl,--build-id=sha1
"$clang/bin/llvm-readelf" -d "$out/libryuadb.so" | grep NEEDED
sha256sum "$out/libryuadb.so"
ls -l "$out/libryuadb.so"
