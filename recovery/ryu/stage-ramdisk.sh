#!/usr/bin/env bash
# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: GPL-3.0-only
# Makes the folder that becomes Ryu Recovery's ramdisk. Used by bootimg.mk.
# Usage: stage-ramdisk.sh <the ROM's recovery/root> <new folder, replaced> <public signing key, from avbtool>
set -euo pipefail
here=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
root=$1 stage=$2 key=$3
[ -s "$key" ] || { echo "stage-ramdisk: no signing key in $key" >&2; exit 1; }
[ -f "$root/prop.default" ] || { echo "stage-ramdisk: $root is not a recovery root" >&2; exit 1; }
rm -rf "$stage"
mkdir -p "$stage"
# No drivers: this ramdisk is unpacked over the one in vendor_boot, whose drivers fit its kernel.
# With our own, recovery could not start from the Linux slot. Not even an empty lib folder: there
# lib is a link to usr/lib, and the kernel would replace it, drivers and all.
[ "$(ls -A "$root/lib" 2>/dev/null || true)" = modules ] || [ ! -e "$root/lib" ] ||
    { echo "stage-ramdisk: $root/lib holds more than drivers" >&2; exit 1; }
tar -C "$root" --exclude=./lib -cf - . | tar -C "$stage" -xf -

mkdir -p "$stage/res/ryu" "$stage/system/bin" "$stage/system/etc/init"
install -m 0644 "$here"/res/{Barlow-Medium.ttf,Barlow-Bold.ttf,Barlow-OFL.txt,RobotoMono-Medium.ttf,RobotoMono-OFL.txt,home.png} "$stage/res/ryu/"
install -m 0644 "$key" "$stage/res/ryu/avb.bin"  # what Check boot partitions compares with
install -m 0755 "$here/kaeru-linux-wipe.sh" "$here"/../{kaeru-burn-wipe,kaeru-recovery-perf}.sh "$stage/system/bin/"
install -m 0644 "$here/init.recovery.ryu.rc" "$here/../init.recovery.kaeru-burn.rc" "$stage/system/etc/init/"

# USB debugging never starts by itself here. When it is switched on by hand on the phone, there is
# no screen that could accept a PC's key.
props=$stage/prop.default
sed -i '/^ro\.adb\.secure\.recovery=/d' "$props"
printf '\nro.adb.secure.recovery=0\n' >> "$props"
