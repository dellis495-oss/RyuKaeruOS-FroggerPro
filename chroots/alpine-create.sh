#!/system/bin/sh
# Create the Alpine Linux aarch64 chroot image once, from an official alpine-minirootfs tarball.
#
#   su -c sh /system_ext/bin/alpine-create.sh /data/local/chroots/alpine-minirootfs-3.21.3-aarch64.tar.gz [size]
#
# size defaults to 8G (sparse ext4: takes only ~10 MB on /data until packages are installed).
# If a matching <tarball>.sha256 sits next to the tarball it is verified first.

SELF=$(readlink -f "$0")
CHROOT=alpine
. "${SELF%/*}/ba-common.sh"
ba_require_root
ba_global_ns "$SELF" "$@"

TARBALL="$1"
SIZE="${2:-8G}"
[ -n "$TARBALL" ] || ba_die "usage: $0 <alpine-minirootfs-*-aarch64.tar.gz> [size, default 8G]"
[ -f "$TARBALL" ] || ba_die "no such file: $TARBALL"
[ -e "$BA_IMG" ] && ba_die "$BA_IMG already exists; not overwriting it"

if [ -f "$TARBALL.sha256" ]; then
    want=$(awk '{ print $1; exit }' "$TARBALL.sha256")
    have=$(sha256sum "$TARBALL" | awk '{ print $1 }')
    [ -n "$want" ] && [ "$want" = "$have" ] || ba_die "sha256 mismatch for $TARBALL (want ${want:-empty}, got ${have:-empty})"
    ba_log "sha256 OK"
fi

mkdir -p "$BA_DIR" "$BA_MNT" || ba_die "cannot create $BA_DIR"
chmod 0700 "$BA_DIR"

ba_log "creating sparse $SIZE image $BA_IMG"
truncate -s "$SIZE" "$BA_IMG" || ba_die "truncate failed"
chmod 0600 "$BA_IMG"
if ! mke2fs -F -q -t ext4 -m 1 -L alpine "$BA_IMG"; then
    rm -f "$BA_IMG"
    ba_die "mke2fs failed"
fi

ba_label_image
mount -t ext4 -o loop,noatime "$BA_IMG" "$BA_MNT" || { rm -f "$BA_IMG"; ba_die "cannot loop-mount $BA_IMG"; }

ba_log "extracting $TARBALL"
if ! tar -xzpf "$TARBALL" -C "$BA_MNT"; then
    umount "$BA_MNT" 2>/dev/null || true
    ba_detach_loops
    ba_die "extract failed; image left at $BA_IMG for inspection"
fi
[ -x "$BA_MNT/sbin/apk" ] || { umount "$BA_MNT" 2>/dev/null || true; ba_detach_loops; ba_die "no /sbin/apk in extracted rootfs"; }

# Ensure both main and community repos are enabled for security/dev packages.
if [ -f "$BA_MNT/etc/apk/repositories" ]; then
    sed -i 's|^#\(https\?://.*/community\)|\1|' "$BA_MNT/etc/apk/repositories"
fi

# Android paranoid network groups so non-root chroot users can open sockets.
for g in aid_inet:3003 aid_net_raw:3004; do
    name=${g%:*}; gid=${g#*:}
    grep -q "^$name:" "$BA_MNT/etc/group" || echo "$name:x:$gid:root" >> "$BA_MNT/etc/group"
done

# Friendly prompt for Alpine ash/bash shells.
cat > "$BA_MNT/root/.profile" <<'EOF'
export PS1='\[\e[1;32m\][kaeru-alpine \W]# \[\e[0m\]'
export PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin
EOF

sync
umount "$BA_MNT" || ba_die "cannot unmount $BA_MNT"
ba_detach_loops
chmod 600 "$BA_IMG"
ba_log "done: $BA_IMG ($(du -h "$BA_IMG" | awk '{ print $1 }') used)"
ba_log "next: CHROOT=alpine sh /system_ext/bin/ba-enter.sh"
