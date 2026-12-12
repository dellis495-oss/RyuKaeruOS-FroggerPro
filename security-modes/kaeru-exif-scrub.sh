#!/system/bin/sh
# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: GPL-3.0-only
# Ryū KaeruOS media metadata scrubber (/system_ext/bin/kaeru-exif-scrub).
#
# Strips EXIF, GPS, XMP, and IPTC metadata from photos in a file or directory
# (default: /storage/emulated/0/DCIM/Camera) using exiftool/mat2 in Kali or BlackArch.
#
# Usage (as root):
#   kaeru-exif-scrub [path]

TARGET="${1:-/storage/emulated/0/DCIM/Camera}"
log() { echo "[kaeru-exif-scrub] $*"; }
die() { echo "[kaeru-exif-scrub] ERROR: $*" >&2; exit 1; }

[ "$(id -u)" = 0 ] || die "run as root"
[ -e "$TARGET" ] || die "path not found: $TARGET"
[ ! -L "$TARGET" ] || die "refusing symlink target: $TARGET"

# Canonicalize before prefix-checking to block `../` traversal outside shared storage.
CANON=$(realpath "$TARGET" 2>/dev/null || readlink -f "$TARGET" 2>/dev/null) || die "cannot resolve path: $TARGET"

# Only shared storage may be scrubbed.
case "$CANON" in
    /storage/emulated/0|/storage/emulated/0/*|/data/media/0|/data/media/0/*) ;;
    *) die "path must resolve under /storage/emulated/0 (got $CANON)" ;;
esac

# The chroots see at most Download (see BA_SDCARD in ba-common.sh), so bind just the target's
# directory at /mnt/kaeru-scrub for this run, and run exiftool through kaeru-chroot-exec.
if [ -d "$CANON" ]; then src=$CANON; inner=/mnt/kaeru-scrub
else src=${CANON%/*}; inner="/mnt/kaeru-scrub/${CANON##*/}"; fi
COMMON=/system_ext/bin/ba-common.sh
[ -f "$COMMON" ] || COMMON=/data/local/chroots/ba-common.sh

for c in kali blackarch; do
    rc=0
    (
        CHROOT=$c; . "$COMMON" || exit 3
        [ -x "$BA_MNT/usr/bin/exiftool" ] || exit 3
        ba_is_mounted "$BA_MNT/proc" || sh "${COMMON%/*}/ba-mount.sh" >/dev/null 2>&1 || exit 3
        mnt="$BA_MNT/mnt/kaeru-scrub"
        ba_mount_at "$mnt" -o bind "$src"
        log "Scrubbing metadata via $c exiftool: $TARGET"
        ba_run_in "$BA_MNT" /usr/bin/exiftool -r -overwrite_original -all= \
            -ext jpg -ext jpeg -ext png -ext webp -ext heic "$inner"
        r=$?
        umount "$mnt" 2>/dev/null || umount -l "$mnt"
        exit $r
    ) || rc=$?
    [ "$rc" = 3 ] && continue
    exit "$rc"
done

die "exiftool not found in mounted Kali/BlackArch chroots (install libimage-exiftool-perl or perl-image-exiftool, or use KaeruFiles' built-in Strip Metadata button)."
