#!/system/bin/sh
# Unmount the BlackArch chroot: every mount under it (deepest first), then the image.
# Refuses while processes are still running inside, unless --force (which kills them).
#
#   su -c sh /data/local/chroots/ba-umount.sh [--force]
#
# Only touches mounts under $BA_MNT, so a running Kali chroot is unaffected.

SELF=$(readlink -f "$0")
. "${SELF%/*}/ba-common.sh"
ba_require_root
ba_global_ns "$SELF" "$@"

FORCE=0
[ "$1" = "--force" ] && FORCE=1

# Stop any host-side Termux:X11 server bound to this chroot's /tmp before unmounting,
# otherwise the process stays alive with an unmounted tmpfs and blocks future X11 startups.
for f in /proc/[0-9]*/cmdline; do
    [ -r "$f" ] || continue
    line=""
    read -r line < "$f" 2>/dev/null || [ -n "$line" ] || continue
    case "$line" in
        "tx11-$CHROOT"*) p=${f#/proc/}; kill -9 "${p%/cmdline}" 2>/dev/null || true ;;
    esac
done

pids=$(ba_chroot_pids)
if [ -n "$pids" ]; then
    if [ "$FORCE" = 1 ]; then
        ba_log "killing processes still inside: $pids"
        # shellcheck disable=SC2086
        kill $pids 2>/dev/null
        sleep 2
        pids=$(ba_chroot_pids)
        # shellcheck disable=SC2086
        [ -n "$pids" ] && kill -9 $pids 2>/dev/null
    else
        ba_die "processes still inside the chroot: $pids (exit them, or use --force)"
    fi
fi

# Submounts of the chroot, longest path first, so children go before parents.
subs=$(awk -v m="$BA_MNT/" 'index($2, m) == 1 { print length($2), $2 }' /proc/mounts \
    | sort -rn | awk '{ print $2 }')
# Unmounting a bind that is still a peer of the phone's /dev unmounts the phone's /dev/pts
# too. Make every bind private first, and leave any we can't alone.
for target in $subs; do
    ba_make_private "$target" 2>/dev/null || true
done
for target in $subs; do
    if ba_is_shared "$target"; then
        ba_log "WARNING: $target is still shared with the phone; left mounted"
        continue
    fi
    umount "$target" 2>/dev/null || umount -l "$target" || ba_log "WARNING: could not unmount $target"
done

if [ "$BA_KEEP_IMAGE" = 1 ]; then
    # Kali: the image stays mounted at the NetHunter path; only the binds were removed.
    ba_log "binds removed; image left mounted at $BA_MNT"
    exit 0
fi
if ba_is_mounted "$BA_MNT"; then
    sync
    umount "$BA_MNT" 2>/dev/null || umount -l "$BA_MNT" || ba_die "could not unmount $BA_MNT"
fi
ba_detach_loops
ba_log "unmounted"
