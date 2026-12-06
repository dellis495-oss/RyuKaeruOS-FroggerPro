#!/system/bin/sh
# SPDX-License-Identifier: GPL-3.0-only
# Create the Parrot OS chroot image once, from one of:
#  - a Parrot "core" arm64 rootfs tarball (.tar.gz) staged by frogger-build/fetch-parrot-rootfs.sh,
#  - stdin (-),
#  - a directory of OCI image layers pulled by RyuHeart: a "layers" file listing
#    "<sha256 hex>.tar.gz" names in order, next to those files. Each is re-checked against its
#    name, then applied with oci-apply-layers.sh (whiteouts honored).
#
#   su -c sh /system_ext/bin/parrot-create.sh /data/local/chroots/parrot-core-arm64.tar.gz [size]
#   su -c sh /system_ext/bin/parrot-create.sh /data/local/chroots/parrot-oci [size]
#
# size defaults to 32G (sparse: only written blocks take space on /data). gzip tarballs only.
# Works on both Ryū KaeruOS (frogger_chroot_image_file) and generic rooted Android (vold_data_file).

CHROOT=parrot
export CHROOT
SELF=$(readlink -f "$0")
. "${SELF%/*}/ba-common.sh"
ba_require_root
ba_global_ns "$SELF" "$@"

TARBALL="$1"
SIZE="${2:-32G}"
[ -n "$TARBALL" ] || ba_die "usage: $0 <parrot-core-arm64.tar.gz|-|layer-dir> [size, default 32G]"
[ "$TARBALL" = "-" ] || [ -f "$TARBALL" ] || [ -d "$TARBALL" ] || ba_die "no such file: $TARBALL"
[ -e "$BA_IMG" ] && ba_die "$BA_IMG already exists; not overwriting it"
ba_is_mounted "$BA_MNT" && ba_die "something is already mounted at $BA_MNT"

if [ -d "$TARBALL" ]; then
    # OCI layer directory: verify every layer against its own sha256 name, keep the order.
    DIR="$TARBALL"
    [ -s "$DIR/layers" ] || ba_die "no layers file in $DIR"
    set --
    while IFS= read -r f || [ -n "$f" ]; do
        [ -n "$f" ] || continue
        hex=${f%.tar.gz}
        case "$f" in *.tar.gz) ;; *) ba_die "bad layer name in $DIR/layers: $f" ;; esac
        case "$hex" in *[!0-9a-f]*) ba_die "bad layer name in $DIR/layers: $f" ;; esac
        [ ${#hex} -eq 64 ] || ba_die "bad layer name in $DIR/layers: $f"
        [ -f "$DIR/$f" ] || ba_die "missing layer $DIR/$f"
        have=$(sha256sum "$DIR/$f" | awk '{ print $1 }')
        [ "$have" = "$hex" ] || ba_die "sha256 mismatch for layer $f"
        set -- "$@" "$DIR/$f"
    done < "$DIR/layers"
    [ $# -gt 0 ] || ba_die "no layers file in $DIR"
    ba_log "sha256 OK for $# layer(s)"
elif [ "$TARBALL" != "-" ] && [ -f "$TARBALL.sha256" ]; then
    want=$(awk '{ print $1; exit }' "$TARBALL.sha256")
    have=$(sha256sum "$TARBALL" | awk '{ print $1 }')
    [ -n "$want" ] && [ "$want" = "$have" ] || ba_die "sha256 mismatch for $TARBALL (want ${want:-empty}, got ${have:-empty})"
    ba_log "sha256 OK"
fi

mkdir -p "$BA_DIR" "${BA_MNT%/*}" "$BA_MNT" || ba_die "cannot create $BA_DIR / $BA_MNT"
chmod 0700 "$BA_DIR"
case "${BA_MNT%/*}" in
    /data|/data/local|"") ;;
    *) chmod 0700 "${BA_MNT%/*}" ;;
esac

ba_log "creating sparse $SIZE image $BA_IMG"
truncate -s "$SIZE" "$BA_IMG" || ba_die "truncate failed"
chmod 0600 "$BA_IMG"
if ! mke2fs -F -q -t ext4 -m 1 -L parrot "$BA_IMG"; then
    rm -f "$BA_IMG"
    ba_die "mke2fs failed"
fi

ba_label_image
mount -t ext4 -o loop,noatime "$BA_IMG" "$BA_MNT" || { rm -f "$BA_IMG"; ba_die "cannot loop-mount $BA_IMG"; }

ba_log "extracting Parrot rootfs into $BA_MNT (takes a few minutes)..."
# fetch-parrot-rootfs.sh packs the rootfs at the tarball root (no top-level dir), so extract
# straight into $BA_MNT. gzip or stdin only. A layer directory goes through oci-apply-layers.sh.
ok=0
if [ -d "$TARBALL" ]; then
    sh "${SELF%/*}/oci-apply-layers.sh" "$BA_MNT" "$@" && ok=1
else
    case "$TARBALL" in
        -)              tar -xpf - -C "$BA_MNT" && ok=1 ;;
        *.tar.gz|*.tgz) tar -xzpf "$TARBALL" -C "$BA_MNT" && ok=1 ;;
        *)              ba_die "unsupported tarball (parrot create expects .tar.gz, - or a layer directory)" ;;
    esac
fi

if [ "$ok" != 1 ]; then
    umount "$BA_MNT" 2>/dev/null || true
    ba_detach_loops
    rm -f "$BA_IMG"
    ba_die "extract failed; removed incomplete image"
fi

if [ ! -x "$BA_MNT/usr/bin/apt" ]; then
    umount "$BA_MNT" 2>/dev/null || true
    ba_detach_loops
    rm -f "$BA_IMG"
    ba_die "no /usr/bin/apt found after extract; removed incomplete image"
fi

# Android requires aid_inet (3003) and aid_net_raw (3004) for non-root users like _apt to open sockets.
for g in aid_inet:3003 aid_net_raw:3004; do
    name=${g%:*}; gid=${g#*:}
    grep -q "^$name:" "$BA_MNT/etc/group" || echo "$name:x:$gid:root,_apt" >> "$BA_MNT/etc/group"
done

# Seed DNS so the first apt-get update can resolve (ba-mount.sh rewrites this on every mount).
printf 'nameserver 1.1.1.1\nnameserver 9.9.9.9\n' > "$BA_MNT/etc/resolv.conf"

sync
umount "$BA_MNT" 2>/dev/null || true
ba_detach_loops

ba_log "mounting to run first apt-get update"
if CHROOT=parrot sh "${SELF%/*}/ba-mount.sh" >/dev/null 2>&1; then
    CHROOT=parrot sh "${SELF%/*}/ba-enter.sh" /bin/sh -c 'apt-get update' || ba_log "apt-get update failed (do it later inside the chroot)"
    CHROOT=parrot sh "${SELF%/*}/ba-umount.sh" >/dev/null 2>&1 || true
else
    ba_log "could not mount for apt-get update; run it later inside the chroot"
fi

ba_log "done: $BA_IMG ($(du -h "$BA_IMG" 2>/dev/null | awk '{ print $1 }') on disk)"
ba_log "next: CHROOT=parrot su -c sh ${SELF%/*}/ba-enter.sh"
