#!/system/bin/sh
# SPDX-License-Identifier: GPL-3.0-only
# Safely expand a sparse ext4 chroot image (blackarch, kali, or alpine) to a larger size
# using truncate + e2fsck + resize2fs (never shrinks; sparse so only written blocks use /data).
#
# Usage (as root):
#   CHROOT=kali sh /system_ext/bin/ba-expand.sh 64G
#   CHROOT=blackarch sh /system_ext/bin/ba-expand.sh 96G

SELF=$(readlink -f "$0")
SCRIPT_DIR="${SELF%/*}"
[ -f "$SCRIPT_DIR/ba-common.sh" ] || SCRIPT_DIR=/system_ext/bin
. "$SCRIPT_DIR/ba-common.sh"
ba_require_root
ba_global_ns "$SELF" "$@"

TARGET="$1"
case "$TARGET" in
    *[Gg]) target_gb="${TARGET%[Gg]}" ;;
    *) ba_die "usage: CHROOT=<blackarch|kali|alpine> $0 <sizeG, e.g. 32G|64G|96G>" ;;
esac
case "$target_gb" in
    ""|*[!0-9]*) ba_die "usage: CHROOT=<blackarch|kali|alpine> $0 <sizeG, e.g. 32G|64G|96G>" ;;
esac

[ -f "$BA_IMG" ] || ba_die "no image at $BA_IMG"

cur_bytes=$(stat -c %s "$BA_IMG" 2>/dev/null || ls -l "$BA_IMG" | awk '{ print $5 }')
[ -n "$cur_bytes" ] || ba_die "cannot read current size of $BA_IMG"
# Android mksh arithmetic is 32-bit (64*1024^3 overflows to 0!); compare in GB via awk.
cur_gb=$(awk -v b="$cur_bytes" 'BEGIN { printf "%d", b / 1073741824 }')
[ "$target_gb" -gt "$cur_gb" ] || ba_die "$BA_IMG is already ${cur_gb}G (>= ${target_gb}G; refusing to shrink)"

ba_log "expanding $BA_IMG -> ${target_gb}G (sparse ext4)"

# Unmount binds + base image cleanly (never lazy-unmount before truncate/e2fsck/resize2fs:
# a lazy unmount leaves ext4 mounted on a busy loop device and corrupts the filesystem).
BA_KEEP_IMAGE=0 sh "$SCRIPT_DIR/ba-umount.sh" --force || true
if ba_is_mounted "$BA_MNT"; then
    umount "$BA_MNT" || ba_die "cannot cleanly unmount $BA_MNT (close all processes using $CHROOT and retry)"
fi
ba_detach_loops
# Verify no loop device is still attached to $BA_IMG before modifying it offline.
for bf in /sys/block/loop*/loop/backing_file; do
    [ -r "$bf" ] || continue
    if [ "$(cat "$bf" 2>/dev/null)" = "$BA_IMG" ]; then
        ba_die "$BA_IMG is still attached to a busy loop device ($bf); aborting resize to prevent corruption"
    fi
done

truncate -s "${target_gb}G" "$BA_IMG" || ba_die "truncate failed"
chmod 0600 "$BA_IMG"

ba_log "checking filesystem with e2fsck..."
e2fsck -fy "$BA_IMG"
rc=$?
# e2fsck returns 0 (clean), 1 (errors corrected), or 2 (corrected; reboot advised — fine for loop image).
if [ "$rc" -gt 2 ]; then
    ba_die "e2fsck failed (exit $rc); not resizing"
fi

ba_log "resizing ext4 to ${target_gb}G..."
resize2fs "$BA_IMG" || ba_die "resize2fs failed"
ba_label_image

ba_log "remounting $CHROOT..."
sh "$SCRIPT_DIR/ba-mount.sh" || ba_die "remount failed after expand"
df -h "$BA_MNT"
ba_log "done: $CHROOT expanded to ${target_gb}G (sparse)."
