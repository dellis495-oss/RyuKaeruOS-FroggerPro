#!/system/bin/sh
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

# Translate Android shared storage path into chroot /mnt/sdcard path.
case "$TARGET" in
    /storage/emulated/0)       CHROOT_TGT="/mnt/sdcard" ;;
    /storage/emulated/0/*)     CHROOT_TGT="/mnt/sdcard/${TARGET#/storage/emulated/0/}" ;;
    /sdcard)                   CHROOT_TGT="/mnt/sdcard" ;;
    /sdcard/*)                 CHROOT_TGT="/mnt/sdcard/${TARGET#/sdcard/}" ;;
    *)                         die "path must be under /storage/emulated/0 (got $TARGET)" ;;
esac

for pair in "kali|/data/local/nhsystem/kali-arm64" "blackarch|/data/local/chroots/blackarch"; do
    c=${pair%%|*}
    base=${pair#*|}
    [ -x "$base/usr/bin/exiftool" ] || continue
    if ! awk -v m="$base/mnt/sdcard" '$2 == m { f = 1 } END { exit !f }' /proc/mounts; then
        CHROOT="$c" sh /system_ext/bin/ba-mount.sh >/dev/null 2>&1 || continue
    fi
    log "Scrubbing metadata via $c exiftool: $TARGET"
    chroot "$base" /usr/bin/exiftool -r -overwrite_original -all= \
        -ext jpg -ext jpeg -ext png -ext webp -ext heic "$CHROOT_TGT"
    exit $?
done

die "exiftool not found in mounted Kali/BlackArch chroots (install libimage-exiftool-perl or perl-image-exiftool, or use KaeruFiles' built-in Strip Metadata button)."
