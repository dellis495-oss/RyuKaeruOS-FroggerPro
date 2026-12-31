#!/usr/bin/env bash
# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: GPL-3.0-only
# Builds Tor for Android (arm64) from the signed official sources in dl/. Result: out/libtor.so,
# a normal program; Android only lets an app start programs that are packed like a library.
set -euo pipefail
V=$(cd "$(dirname "$0")" && pwd); R=${ROM_ROOT:-$V/../android/lineage-24.0}
TOR=tor-0.4.9.18 EVENT=libevent-2.1.13-stable SSL=openssl-3.5.10 API=31
export GNUPGHOME=$V/gpg
# Only these signers count, whatever else is in the key ring.
signed() { gpg --status-fd 1 --verify "$V/dl/$1.asc" "$V/dl/$1" 2>/dev/null | grep -q "^\[GNUPG:\] VALIDSIG .* $2\$" || { echo "bad signature: $1" >&2; exit 1; }; }
signed $TOR.tar.gz.sha256sum B74417EDDF22AC9F9E90F49142E86A2A11F48D36
(cd "$V/dl" && sha256sum -c --quiet $TOR.tar.gz.sha256sum)
signed $EVENT.tar.gz 2133BC600AB133E1D826D173FE43009C4607B1FB
signed $SSL.tar.gz B146647E45A7B33947AB226B2A2C87D161692D40

W=$V/work; P=$W/prefix; rm -rf "$W"; mkdir -p "$P" "$W/bin" "$V/out"
SR=$W/sysroot; mkdir -p "$SR/usr/lib/aarch64-linux-android"
cp -rL "$R/out/soong/ndk/sysroot/usr/include" "$SR/usr/"
cp -rL "$R/out/soong/ndk/sysroot/usr/lib/aarch64-linux-android/$API" "$SR/usr/lib/aarch64-linux-android/"
for o in crtbegin_dynamic crtend_android; do
    cp "$(find "$R/out/soong/.intermediates/bionic/libc/$o" -path "*_apex$API/$o.o" | grep android_arm64 | head -1)" "$SR/usr/lib/aarch64-linux-android/$API/"
done
C=$R/prebuilts/clang/host/linux-x86/clang-r596125/bin
printf '#!/bin/sh\nexec "%s" --target=aarch64-linux-android%s --sysroot="%s" "$@"\n' "$C/clang" $API "$SR" > "$W/bin/acc"; chmod +x "$W/bin/acc"
export CC=$W/bin/acc AR=$C/llvm-ar RANLIB=$C/llvm-ranlib STRIP=$C/llvm-strip NM=$C/llvm-nm LD=$C/ld.lld
export CFLAGS="-O2 -fPIC -fstack-protector-strong -D_FORTIFY_SOURCE=2 -mbranch-protection=standard -ffile-prefix-map=$W=." LDFLAGS="-fuse-ld=lld -Wl,-z,relro,-z,now,-z,max-page-size=16384"
J=${JOBS:-8}
for a in $TOR $EVENT $SSL; do tar -xf "$V/dl/$a.tar.gz" -C "$W"; done
echo 'int main(void){return 0;}' > "$W/t.c"; "$CC" $CFLAGS $LDFLAGS -pie "$W/t.c" -o "$W/t"

(cd "$W/$SSL" && ./Configure linux-aarch64 no-shared no-tests no-apps no-docs no-engine no-legacy no-dso no-module no-comp no-ssl3 no-dtls \
    --prefix="$P" --libdir=lib > ../ssl.log && make -j"$J" build_libs >> ../ssl.log 2>&1 && make install_dev >> ../ssl.log 2>&1) || { tail -20 "$W/ssl.log"; exit 1; }
echo "OpenSSL done"
(cd "$W/$EVENT" && ./configure --host=aarch64-linux-android --prefix="$P" --disable-shared --enable-static --disable-openssl --disable-samples \
    --disable-libevent-regress --disable-debug-mode > ../event.log 2>&1 && make -j"$J" >> ../event.log 2>&1 && make install >> ../event.log 2>&1) || { tail -20 "$W/event.log"; exit 1; }
echo "libevent done"
(cd "$W/$TOR" && ./configure --host=aarch64-linux-android --prefix=/ --disable-asciidoc --disable-manpage --disable-html-manual --disable-unittests \
    --disable-module-relay --disable-module-dirauth --disable-lzma --disable-zstd --disable-systemd --disable-seccomp --disable-tool-name-check \
    --enable-static-openssl --with-openssl-dir="$P" --enable-static-libevent --with-libevent-dir="$P" --disable-gcc-hardening \
    LDFLAGS="$LDFLAGS -pie" > ../tor.log 2>&1 && make -j"$J" src/app/tor >> ../tor.log 2>&1) || { tail -25 "$W/tor.log"; exit 1; }
"$STRIP" -o "$V/out/libtor.so" "$W/$TOR/src/app/tor"
ls -la "$V/out/libtor.so"; "$C/llvm-readelf" -d "$V/out/libtor.so" | grep NEEDED
