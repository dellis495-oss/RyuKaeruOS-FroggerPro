#!/system/bin/sh
# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: GPL-3.0-only
# Create an Android chroot from a RyuKaeru Linux (slot b) ryu-box container.
#
# On Linux:   sudo ryu-box export-rootfs <box>   -> ~/RyuBox/<box>-rootfs-<date>.tar.gz (+ .sha256)
# On Android: su -c sh /system_ext/bin/ryubox-import.sh <blackarch|parrot|alpine> [archive] [size]
#
# Mounts the ryu_linux partition's (45 or 55 GiB) pmOS_root read-only (loop, offset into its nested
# GPT, no journal replay), copies the newest matching archive (or the one named) and its
# .sha256 into /data/local/chroots/import, unmounts, then runs the normal create script for
# that chroot, which checks the sha256 and refuses to replace an existing image.
# Never writes to ryu_linux.

set -euo pipefail
export LC_ALL=C
BA_SDCARD=${BA_SDCARD:-}
BA_IN_GLOBAL_NS=${BA_IN_GLOBAL_NS:-}
BOX="${1:-}"
case "$BOX" in
    blackarch) CHROOT=blackarch CREATE=ba-create.sh ;;
    parrot)    CHROOT=parrot    CREATE=parrot-create.sh ;;
    alpine)    CHROOT=alpine    CREATE=alpine-create.sh ;;
    *) echo "usage: $0 <blackarch|parrot|alpine> [archive-name] [size]" >&2; exit 1 ;;
esac
export CHROOT
ROOT=$(dirname "$(readlink -f "$0")")
SELF="$ROOT/ryubox-import.sh"
. "$ROOT/ba-common.sh"
ba_require_root
ba_global_ns "$SELF" "$@"

NAME="${2:-}"
SIZE="${3:-}"
[ -e "$BA_IMG" ] && ba_die "$BA_IMG already exists; remove that chroot first"

DEV=${RYU_LINUX_DEV:-/dev/block/by-name/ryu_linux}   # override only for tests
ROOT_OFFSET=$((124928 * 4096))  # nested GPT p2 pmOS_root (frogger-build/ryu_linux_layout.py)
[ -b "$DEV" ] || ba_die "no ryu_linux partition ($DEV); slot b is not on the ryu_linux layout"
# p2 ends 6 blocks before the partition end (backup GPT). 45 GiB until the 55 GiB grow.
case "$(blockdev --getsize64 "$DEV")" in
    48318382080) ROOT_BYTES=$((11671547 * 4096)) ;;   # 45 GiB
    59055800320) ROOT_BYTES=$((14292987 * 4096)) ;;   # 55 GiB
    *) ba_die "$DEV is not a 45 or 55 GiB ryu_linux partition" ;;
esac

MNT="$BA_DIR/.ryu_linux"
IMPORT="$BA_DIR/import"
LOOP=""
cleanup() {
    if [ -n "$LOOP" ] && ba_is_mounted "$MNT"; then umount "$MNT" 2>/dev/null; fi
    [ -n "$LOOP" ] && losetup -d "$LOOP" 2>/dev/null
    rmdir "$MNT" 2>/dev/null || :
}

for dir in "$BA_DIR" "$MNT" "$IMPORT"; do
    [ ! -L "$dir" ] || ba_die "refusing symlink at $dir"
done
mkdir -p "$MNT" "$IMPORT" || ba_die "cannot create $MNT"
chmod 0700 "$IMPORT"
ba_is_mounted "$MNT" && ba_die "something is already mounted at $MNT"
trap cleanup EXIT
trap "exit 1" INT TERM
LOOP=$(losetup -r -s -f -o "$ROOT_OFFSET" -S "$ROOT_BYTES" "$DEV") || ba_die "losetup failed"
[ -b "$LOOP" ] || ba_die "losetup gave no device"
# Match slotb-crypt/lib.sh. A stale ext4 signature may survive an interrupted
# conversion. Reject either LUKS header before any filesystem mount attempt.
read_hex() {
    od -An -tx1 -j "$1" -N "$2" "$LOOP" | tr -d '[:space:]'
}
for at in 0 16384 32768 65536 131072 262144 524288 1048576 2097152 4194304; do
    magic=$(read_hex "$at" 6) || ba_die "cannot inspect slot b header"
    [ "${#magic}" = 12 ] || ba_die "short read of slot b header"
    case "$magic" in
        4c554b53babe|534b554cbabe)
            ba_die "slot b has a LUKS header; export and transfer the archive from unlocked Linux" ;;
    esac
done
[ "$(read_hex 1080 2)" = 53ef ] || ba_die "slot b is not a plain ext4 root"
mount -t ext4 -o ro,noload,nodev,nosuid,noexec "$LOOP" "$MNT" || ba_die "cannot mount pmOS_root read-only"
[ -f "$MNT/etc/os-release" ] || ba_die "ryu_linux does not look like a Linux root"

SRC="$MNT/home/ryu/RyuBox"
# A symlink on the Linux filesystem can point outside the mount on Android.
for dir in "$MNT/home" "$MNT/home/ryu" "$SRC"; do
    [ ! -L "$dir" ] || ba_die "refusing symlink at $dir"
done
if [ -z "$NAME" ]; then
    # Glob in C order. Parsing ls output would treat embedded newlines as paths.
    for candidate in "$SRC/$BOX"-rootfs-*.tar.gz; do
        [ -f "$candidate" ] || continue
        NAME=${candidate##*/}
    done
fi
[ -n "$NAME" ] || ba_die "no $BOX rootfs in ~/RyuBox on slot b (run: sudo ryu-box export-rootfs $BOX)"
case "$NAME" in */*|.*|*[!A-Za-z0-9._-]*) ba_die "archive name must be a plain file name" ;; esac
case "$NAME" in "$BOX"-rootfs-*.tar.gz) ;; *) ba_die "archive must be named $BOX-rootfs-*.tar.gz" ;; esac
FILE="$SRC/$NAME"
[ ! -L "$FILE" ] && [ -f "$FILE" ] || ba_die "expected a regular archive"
[ ! -L "$FILE.sha256" ] && [ -f "$FILE.sha256" ] || ba_die "expected a regular checksum file"
BASE=$NAME
ba_log "copying $BASE from slot b ($(du -h "$FILE" | awk '{ print $1 }'))"
rm -f "$IMPORT/$BASE" "$IMPORT/$BASE.sha256"
cp "$FILE" "$IMPORT/$BASE" && cp "$FILE.sha256" "$IMPORT/$BASE.sha256" || ba_die "copy failed"
cleanup
trap - EXIT INT TERM

want=$(awk '{ print $1; exit }' "$IMPORT/$BASE.sha256")
have=$(sha256sum "$IMPORT/$BASE" | awk '{ print $1 }')
[ -n "$want" ] && [ "$want" = "$have" ] || { rm -f "$IMPORT/$BASE"; ba_die "sha256 mismatch after copy"; }
ba_log "sha256 OK; creating the $CHROOT chroot"

if [ -n "$SIZE" ]; then
    sh "$ROOT/$CREATE" "$IMPORT/$BASE" "$SIZE"
else
    sh "$ROOT/$CREATE" "$IMPORT/$BASE"
fi
rc=$?
[ "$rc" = 0 ] && rm -f "$IMPORT/$BASE" "$IMPORT/$BASE.sha256"
exit "$rc"
