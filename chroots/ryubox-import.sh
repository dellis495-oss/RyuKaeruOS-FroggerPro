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

BOX="$1"
case "$BOX" in
    blackarch) CHROOT=blackarch CREATE=ba-create.sh ;;
    parrot)    CHROOT=parrot    CREATE=parrot-create.sh ;;
    alpine)    CHROOT=alpine    CREATE=alpine-create.sh ;;
    *) echo "usage: $0 <blackarch|parrot|alpine> [archive-name] [size]" >&2; exit 1 ;;
esac
export CHROOT
SELF=$(readlink -f "$0")
. "${SELF%/*}/ba-common.sh"
ba_require_root
ba_global_ns "$SELF" "$@"

NAME="$2"
SIZE="$3"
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
    if ba_is_mounted "$MNT"; then umount "$MNT" 2>/dev/null; fi
    [ -n "$LOOP" ] && losetup -d "$LOOP" 2>/dev/null
    rmdir "$MNT" 2>/dev/null
}
trap cleanup EXIT INT TERM

mkdir -p "$MNT" "$IMPORT" || ba_die "cannot create $MNT"
chmod 0700 "$IMPORT"
ba_is_mounted "$MNT" && ba_die "something is already mounted at $MNT"
LOOP=$(losetup -r -s -f -o "$ROOT_OFFSET" -S "$ROOT_BYTES" "$DEV") || ba_die "losetup failed"
[ -b "$LOOP" ] || ba_die "losetup gave no device"
mount -t ext4 -o ro,noload,nodev,nosuid,noexec "$LOOP" "$MNT" || ba_die "cannot mount pmOS_root read-only"
[ -f "$MNT/etc/os-release" ] || ba_die "ryu_linux does not look like a Linux root"

SRC="$MNT/home/ryu/RyuBox"
if [ -n "$NAME" ]; then
    case "$NAME" in */*|.*|*[!A-Za-z0-9._-]*) ba_die "archive name must be a plain file name" ;; esac
    case "$NAME" in "$BOX"-rootfs-*.tar.gz) ;; *) ba_die "archive must be named $BOX-rootfs-*.tar.gz" ;; esac
    FILE="$SRC/$NAME"
else
    FILE=$(ls -1 "$SRC/$BOX"-rootfs-*.tar.gz 2>/dev/null | sort | tail -n 1)
fi
[ -n "$FILE" ] && [ -f "$FILE" ] && [ ! -L "$FILE" ] \
    || ba_die "no $BOX rootfs in ~/RyuBox on slot b (run: sudo ryu-box export-rootfs $BOX)"
[ -f "$FILE.sha256" ] || ba_die "missing $(basename "$FILE").sha256 next to the archive"

BASE=$(basename "$FILE")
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
    sh "${SELF%/*}/$CREATE" "$IMPORT/$BASE" "$SIZE"
else
    sh "${SELF%/*}/$CREATE" "$IMPORT/$BASE"
fi
rc=$?
[ "$rc" = 0 ] && rm -f "$IMPORT/$BASE" "$IMPORT/$BASE.sha256"
exit "$rc"
