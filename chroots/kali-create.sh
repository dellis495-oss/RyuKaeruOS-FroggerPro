#!/system/bin/sh
# SPDX-License-Identifier: GPL-3.0-only
# Create the Kali Linux chroot image once, from an official Kali NetHunter arm64 rootfs tarball
# (.tar.xz or .tar.gz) or from stdin (-).
#
#   su -c sh /system_ext/bin/kali-create.sh /data/local/chroots/kali-nethunter-rootfs-minimal-arm64.tar.xz [size]
#
# size defaults to 64G (sparse: only written blocks take space on /data).
# Works on both Ryū KaeruOS (frogger_chroot_image_file) and generic rooted Android (vold_data_file).

CHROOT=kali
export CHROOT
SELF=$(readlink -f "$0")
. "${SELF%/*}/ba-common.sh"
ba_require_root
ba_global_ns "$SELF" "$@"

TARBALL="$1"
SIZE="${2:-64G}"
[ -n "$TARBALL" ] || ba_die "usage: $0 <kali-rootfs.tar.xz|tar.gz|-> [size, default 64G]"
[ "$TARBALL" = "-" ] || [ -f "$TARBALL" ] || ba_die "no such file: $TARBALL"
[ -e "$BA_IMG" ] && ba_die "$BA_IMG already exists; not overwriting it"
ba_is_mounted "$BA_MNT" && ba_die "something is already mounted at $BA_MNT"

if [ "$TARBALL" != "-" ] && [ -f "$TARBALL.sha256" ]; then
    want=$(awk '{ print $1; exit }' "$TARBALL.sha256")
    have=$(sha256sum "$TARBALL" | awk '{ print $1 }')
    [ -n "$want" ] && [ "$want" = "$have" ] || ba_die "sha256 mismatch for $TARBALL (want ${want:-empty}, got ${have:-empty})"
    ba_log "sha256 OK"
fi

# Find an xz decompressor if needed.
find_xzcat() {
    for bin in /vendor/bin/xz /system/bin/xz /system_ext/bin/xz; do
        [ -x "$bin" ] && { echo "$bin -dc"; return 0; }
    done
    command -v xz >/dev/null 2>&1 && { echo "xz -dc"; return 0; }
    for bb in /data/adb/ksu/bin/busybox /data/adb/magisk/busybox /data/adb/ap/bin/busybox /system/bin/busybox; do
        [ -x "$bb" ] && "$bb" xzcat --help >/dev/null 2>&1 && { echo "$bb xzcat"; return 0; }
    done
    command -v busybox >/dev/null 2>&1 && busybox xzcat --help >/dev/null 2>&1 && { echo "busybox xzcat"; return 0; }
    return 1
}

mkdir -p "$BA_DIR" "${BA_MNT%/*}" "$BA_MNT" || ba_die "cannot create $BA_DIR / $BA_MNT"
chmod 0700 "$BA_DIR"
# Keep parent dir root-only (0700) to protect chroot /tmp X11 sockets (matches ba-mount.sh).
case "${BA_MNT%/*}" in
    /data|/data/local|"") ;;
    *) chmod 0700 "${BA_MNT%/*}" ;;
esac

ba_log "creating sparse $SIZE image $BA_IMG"
truncate -s "$SIZE" "$BA_IMG" || ba_die "truncate failed"
chmod 0600 "$BA_IMG"
if ! mke2fs -F -q -t ext4 -m 1 -L kali "$BA_IMG"; then
    rm -f "$BA_IMG"
    ba_die "mke2fs failed"
fi

ba_label_image
mount -t ext4 -o loop,noatime "$BA_IMG" "$BA_MNT" || { rm -f "$BA_IMG"; ba_die "cannot loop-mount $BA_IMG"; }

ba_log "extracting Kali rootfs into $BA_MNT (takes a few minutes)..."
# Official NetHunter rootfs tarballs have a single top-level kali-arm64/ directory. Extract it
# as-is inside $BA_MNT (nothing can write outside the loop-mounted ext4), then move its contents
# up. Do NOT use --strip-components: toybox tar strips entry names but not hard-link targets, so
# every hard link (perl, gzip, klibc tools...) fails with "can't link 'kali-arm64/...'".
ok=0
case "$TARBALL" in
    -)
        tar -xpf - -C "$BA_MNT" && ok=1
        ;;
    *.tar.xz|*.txz)
        XZCAT=$(find_xzcat) || { umount "$BA_MNT" 2>/dev/null || true; ba_detach_loops; rm -f "$BA_IMG"; ba_die "no xz/busybox xzcat found to extract .tar.xz"; }
        ba_log "using decompressor: $XZCAT"
        xz_rc_file="$BA_DIR/.kali-xz-rc.$$"
        rm -f "$xz_rc_file"
        ( $XZCAT "$TARBALL"; echo "$?" > "$xz_rc_file" ) | tar -xpf - -C "$BA_MNT"
        tar_rc=$?
        xz_rc=$(cat "$xz_rc_file" 2>/dev/null)
        rm -f "$xz_rc_file"
        [ "$tar_rc" -eq 0 ] && [ "$xz_rc" = "0" ] && ok=1
        ;;
    *.tar.gz|*.tgz)
        tar -xzpf "$TARBALL" -C "$BA_MNT" && ok=1
        ;;
    *)
        tar -xpf "$TARBALL" -C "$BA_MNT" && ok=1
        ;;
esac

# Flatten the single top-level directory (kali-arm64/ or similar) into $BA_MNT.
if [ "$ok" = 1 ] && [ ! -d "$BA_MNT/usr" ]; then
    top=""
    for e in "$BA_MNT"/* "$BA_MNT"/.[!.]* "$BA_MNT"/..?*; do
        [ -e "$e" ] || [ -L "$e" ] || continue
        [ "$e" = "$BA_MNT/lost+found" ] && continue
        if [ -z "$top" ] && [ -d "$e" ] && [ ! -L "$e" ]; then top=$e; else top=""; break; fi
    done
    if [ -n "$top" ] && [ -d "$top/usr" ]; then
        ba_log "moving ${top##*/}/ up to the image root"
        for e in "$top"/* "$top"/.[!.]* "$top"/..?*; do
            [ -e "$e" ] || [ -L "$e" ] || continue
            n=${e##*/}
            if [ "$n" = lost+found ] && [ -d "$BA_MNT/lost+found" ]; then rm -rf "$e"; continue; fi
            mv "$e" "$BA_MNT/" || { ok=0; break; }
        done
        [ "$ok" = 1 ] && { rmdir "$top" || ok=0; }
    else
        ok=0
    fi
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

sync
ba_log "done: $BA_IMG ($(du -h "$BA_IMG" | awk '{ print $1 }') on disk), mounted at $BA_MNT"
ba_log "next: CHROOT=kali su -c sh ${SELF%/*}/ba-enter.sh"
