#!/system/bin/sh
# Shared settings and helpers for the BlackArch chroot scripts (sourced, not run).
# Plan: FROGGERPRO_BUILD_ROADMAP.md, Phase 5 "BlackArch plan".
#
# Everything lives outside /data/local/nhsystem and nothing is named kali-*, so the
# NetHunter installer (which hunts for nhsystem/kali-* and kills its users) never
# touches it. Override any of these from the environment.

BA_DIR="${BA_DIR:-/data/local/chroots}"
BA_SHARED_MNT="${BA_SHARED_MNT:-/data/local/ryu-shared}"
BA_IMG_SHARED=0

# True if $1 is a mount point (exact match on the mount path).
ba_is_mounted() {
    awk -v m="$1" '$2 == m { found = 1 } END { exit !found }' /proc/mounts
}

# CHROOT selects the profile: blackarch (default), kali, alpine or parrot. Kali's image is mounted
# permanently at boot (chroot-image-mount.sh) at the path the NetHunter app expects, so
# for Kali ba-umount.sh removes only the binds and leaves the image mounted (unless it lives on
# the shared encrypted volume, where locking needs a clean unmount).
CHROOT="${CHROOT:-blackarch}"
if [ -z "${BA_IMG:-}" ] && ba_is_mounted "$BA_SHARED_MNT" \
    && [ -f "$BA_SHARED_MNT/chroots/$CHROOT.img" ] && [ ! -L "$BA_SHARED_MNT/chroots/$CHROOT.img" ]; then
    BA_IMG="$BA_SHARED_MNT/chroots/$CHROOT.img"
    BA_IMG_SHARED=1
fi
case "$CHROOT" in
    blackarch)
        BA_IMG="${BA_IMG:-$BA_DIR/blackarch.img}"
        BA_MNT="${BA_MNT:-$BA_DIR/blackarch}"
        BA_ROOTFS_CHECK="${BA_ROOTFS_CHECK:-/usr/bin/pacman}"
        BA_KEEP_IMAGE="${BA_KEEP_IMAGE:-0}"
        ;;
    kali)
        BA_IMG="${BA_IMG:-$BA_DIR/kali.img}"
        BA_MNT="${BA_MNT:-/data/local/nhsystem/kali-arm64}"
        BA_ROOTFS_CHECK="${BA_ROOTFS_CHECK:-/usr/bin/apt}"
        if [ -z "${BA_KEEP_IMAGE:-}" ]; then
            if [ "$BA_IMG_SHARED" = 1 ]; then BA_KEEP_IMAGE=0; else BA_KEEP_IMAGE=1; fi
        fi
        ;;
    alpine)
        BA_IMG="${BA_IMG:-$BA_DIR/alpine.img}"
        BA_MNT="${BA_MNT:-$BA_DIR/alpine}"
        BA_ROOTFS_CHECK="${BA_ROOTFS_CHECK:-/sbin/apk}"
        BA_KEEP_IMAGE="${BA_KEEP_IMAGE:-0}"
        ;;
    parrot)
        BA_IMG="${BA_IMG:-$BA_DIR/parrot.img}"
        BA_MNT="${BA_MNT:-$BA_DIR/parrot}"
        BA_ROOTFS_CHECK="${BA_ROOTFS_CHECK:-/usr/bin/apt}"
        BA_KEEP_IMAGE="${BA_KEEP_IMAGE:-0}"
        ;;
    *)
        echo "[chroot] ERROR: unknown CHROOT=$CHROOT (blackarch|kali|alpine|parrot)" >&2; exit 1 ;;
esac
# How much of the phone's shared storage the chroot sees at /mnt/sdcard:
#   download (default)  only Download, at /mnt/sdcard/Download (where RyuHeart's tools save)
#   full                all of shared storage (photos, documents, other apps' files)
#   none                nothing
# Set per chroot with: echo full > /data/local/chroots/<chroot>.storage   (1 = full, 0 = none)
if [ -z "$BA_SDCARD" ] && [ -r "$BA_DIR/$CHROOT.storage" ]; then
    read -r BA_SDCARD < "$BA_DIR/$CHROOT.storage" || true
fi
case "${BA_SDCARD:-download}" in
    1|full) BA_SDCARD=full ;;
    0|none|off) BA_SDCARD=none ;;
    *) BA_SDCARD=download ;;
esac
# 1 = pass USB hardware into the chroot's /dev: /dev/bus/usb (SDR, HackRF, USB Wi-Fi via libusb)
# and USB serial/video nodes. The phone's own partitions and devices are never passed in.
BA_DEV_HW="${BA_DEV_HW:-1}"
# Used only when the phone's own DNS servers can't be read.
BA_DNS_FALLBACK="${BA_DNS_FALLBACK:-1.1.1.1 9.9.9.9}"

ba_log() { echo "[$CHROOT] $*"; }
ba_die() { echo "[$CHROOT] ERROR: $*" >&2; exit 1; }

ba_require_root() {
    [ "$(id -u)" = 0 ] || ba_die "run as root, e.g.: su -c sh $0"
}

# su (KernelSU or Magisk) may start us in a private mount namespace. Mounts made
# there vanish with the session and are invisible to other apps, so re-run the
# calling script inside init's namespace. Call as: ba_global_ns "$0" "$@"
ba_global_ns() {
    [ -n "$BA_IN_GLOBAL_NS" ] && return 0
    if [ "$(readlink /proc/self/ns/mnt)" != "$(readlink /proc/1/ns/mnt)" ]; then
        command -v nsenter >/dev/null 2>&1 || ba_die "not in init's mount namespace and no nsenter"
        BA_IN_GLOBAL_NS=1 exec nsenter -t 1 -m -- /system/bin/sh "$@"
    fi
    BA_IN_GLOBAL_NS=1
    export BA_IN_GLOBAL_NS
}

# Make the mount at $1 and everything under it private, so mounts and unmounts inside the
# chroot never propagate to the phone's own /dev, /dev/pts or /sys. A bind of the host's
# /dev joins its shared peer group; mounting or unmounting the chroot's /dev/pts then does
# the same to the phone's /dev/pts, which breaks /dev/ptmx for every terminal (RyuHeart:
# "Cannot open /dev/ptmx"). Android's toybox mount has no propagation flags at all
# ("--make-rprivate" and "-o rprivate" both fail with "bad /etc/fstab"), so use a busybox:
# KernelSU's (present whenever we have root), Magisk's, or one on PATH.
BA_BUSYBOX="${BA_BUSYBOX:-}"
ba_make_private() {
    if [ -z "$BA_BUSYBOX" ]; then
        for b in /data/adb/ksu/bin/busybox /data/adb/magisk/busybox "$(command -v busybox 2>/dev/null)"; do
            [ -n "$b" ] && [ -x "$b" ] && { BA_BUSYBOX=$b; break; }
        done
    fi
    [ -n "$BA_BUSYBOX" ] || return 1
    "$BA_BUSYBOX" mount --make-rprivate "$1" || return 1
    ! ba_is_shared "$1"
}

# True if the mount at exactly $1 is still in a shared peer group.
ba_is_shared() {
    awk -v m="$1" '$5 == m { for (i = 7; $i != "-"; i++) if ($i ~ /^shared:/) s = 1 } END { exit !s }' \
        /proc/self/mountinfo
}

# Phone's active DNS servers (prefer VPN/active non-empty DnsAddresses), or the fallback.
ba_dns_servers() {
    conn=$(dumpsys connectivity 2>/dev/null)
    # Prefer VPN network DNS if active so chroots never leak clearnet DNS around a VPN.
    # Match the agent's "ni{VPN" type: every network's capabilities list "NOT_VPN", so a
    # plain /VPN/ match picked the first (cellular) network, whose carrier DNS is
    # unreachable over Wi-Fi.
    servers=$(printf '%s\n' "$conn" \
        | awk '/NetworkAgentInfo\{.*ni\{VPN / { print; exit }' \
        | sed -n 's/.*DnsAddresses: \[\([^]]*\)\].*/\1/p' | tr -d '/' | tr ',' ' ')
    if [ -z "$(echo "$servers" | tr -d ' \t')" ]; then
        # Otherwise the default network's DNS, not whichever network is listed first.
        def=$(printf '%s\n' "$conn" | sed -n 's/^Active default network: \([0-9][0-9]*\).*/\1/p' | head -n 1)
        servers=$(printf '%s\n' "$conn" \
            | grep -m 1 "NetworkAgentInfo{network{$def}" \
            | sed -n 's/.*DnsAddresses: \[\([^]]*\)\].*/\1/p' \
            | tr -d '/' | tr ',' ' ')
    fi
    [ -n "$(echo "$servers" | tr -d ' \t')" ] || servers="$BA_DNS_FALLBACK"
    echo "$servers"
}

# The loop driver reads the image as the kernel (u:r:kernel:s0), which SELinux only allows
# for a few file types; files under /data/local are system_data_file and fail with I/O
# errors. Prefer the ROM's dedicated type, fall back to AOSP's vold_data_file (which
# kernel.te already lets the kernel read/write for vold's loop images).
# Pick the type by what the installed policy defines: KernelSU's root domain has mac_admin,
# so chcon to an undefined type "succeeds" and leaves an unlabeled file the kernel can't read.
ba_label_image() {
    if grep -qs 'frogger_chroot_image_file' /system_ext/etc/selinux/system_ext_sepolicy.cil; then
        ctx=u:object_r:frogger_chroot_image_file:s0
    else
        ctx=u:object_r:vold_data_file:s0
    fi
    chcon "$ctx" "$BA_IMG" || ba_die "cannot set $ctx on $BA_IMG"
}

# Detach loop devices still backed by the image (after it is unmounted).
ba_detach_loops() {
    img=$(readlink -f "$BA_IMG")
    for f in /sys/block/loop*/loop/backing_file; do
        [ -r "$f" ] || continue
        [ "$(cat "$f")" = "$img" ] || continue
        dev=${f#/sys/block/}; dev=${dev%%/*}
        for node in /dev/block/$dev /dev/$dev; do
            [ -b "$node" ] && losetup -d "$node" 2>/dev/null && break
        done
    done
}

# PIDs whose root directory is inside the chroot.
# PIDs whose root directory is $1 or below it. One `ls` for all processes: a readlink per
# process forks ~850 times on this phone and took about 30 s, four chroots at once even longer.
ba_pids_rooted_under() {
    ls -l /proc/[0-9]*/root 2>/dev/null | awk -v m="$1" '
        { t = $NF; l = $(NF - 2) }
        t == m || index(t, m "/") == 1 { sub("^/proc/", "", l); sub("/root$", "", l); print l }'
}

ba_chroot_pids() {
    ba_pids_rooted_under "$BA_MNT"
}

# --- Entering a chroot --------------------------------------------------------------------------
# kaeru-chroot-exec (ROM, /system_ext/bin) chroots and drops root's escape capabilities
# (SYS_ADMIN, SYS_PTRACE, SYS_MODULE, SYS_RAWIO, MKNOD, SYS_CHROOT, DAC_READ_SEARCH, BPF...) before
# exec. Without it a chroot is not a boundary: root inside reaches the phone via /proc/1/root.
BA_EXEC="${BA_EXEC:-/system_ext/bin/kaeru-chroot-exec}"

# ba_exec_in <root> [-u NAME] [-n] [-P] [-U UID:GID[:G1,G2...]] <command...>   (execs; never returns)
# Falls back to plain chroot only when the ROM has no helper (older build), and says so. -U never
# falls back: a plain chroot would run the command as root, so it is refused without the helper.
ba_exec_in() {
    _r="$1"; shift
    if [ -x "$BA_EXEC" ]; then
        _o=""
        while :; do
            case "$1" in
                -u|-U) _o="$_o $1 $2"; shift 2 ;;
                -n|-P) _o="$_o $1"; shift ;;
                *) break ;;
            esac
        done
        # _o holds only -u NAME, -U SPEC (digits, ':' and ','), -n, -P (NAME is a profile id), so word splitting is wanted.
        # shellcheck disable=SC2086
        exec "$BA_EXEC" $_o "$_r" "$@"
    fi
    echo "[chroot] WARNING: $BA_EXEC missing: entering with FULL root (no isolation)" >&2
    _h=""
    while :; do
        case "$1" in
            -u) _h="$2"; shift 2 ;;
            -U) echo "[chroot] ERROR: -U needs $BA_EXEC (refusing to run as root)" >&2; exit 1 ;;
            -n|-P) shift ;;
            *) break ;;
        esac
    done
    if [ -n "$_h" ] && unshare -u true 2>/dev/null; then
        exec unshare -u /system/bin/sh -c 'hostname "$0" 2>/dev/null; exec chroot "$@"' "$_h" "$_r" "$@"
    fi
    exec chroot "$_r" "$@"
}

# --- Mounting the pseudo filesystems -----------------------------------------------------------

# ba_mount_at <absolute target> <mount args...>: mount once, then make it private (see
# ba_make_private). Fails closed: a shared /dev bind is what took the phone's /dev/pts away.
ba_mount_at() {
    _t="$1"; shift
    mkdir -p "$_t" 2>/dev/null || [ -e "$_t" ]
    if ! ba_is_mounted "$_t"; then
        mount "$@" "$_t" || ba_die "mount failed: $* -> $_t"
    fi
    ba_make_private "$_t" || ba_die "could not make $_t private (no busybox?)"
}

# True if the mount at exactly $1 is read-only.
ba_is_ro() {
    awk -v m="$1" '$2 == m { split($4, o, ","); ro = (o[1] == "ro") } END { exit !ro }' /proc/mounts
}

# ba_bind_ro <source> <absolute target>: bind, then remount read-only. Also turns an existing
# read-write bind read-only in place, so running chroots get it without a restart.
ba_bind_ro() {
    ba_mount_at "$2" -o bind "$1"
    # toybox turns remount,ro,bind into a superblock remount (EBUSY for sysfs); busybox doesn't.
    ba_is_ro "$2" || "$BA_BUSYBOX" mount -o remount,ro,bind "$2" || ba_die "cannot make $2 read-only"
}

# Old ba-mount.sh bound the phone's whole /dev; it still has /dev/block in it.
ba_dev_is_host_bind() {
    [ -d "$1/dev/block" ] && ba_is_mounted "$1/dev"
}

# ba_mknod_like <host char device> <target>: same numbers, mode 0660 (never block devices).
ba_mknod_like() {
    [ -c "$1" ] && [ ! -e "$2" ] || return 0
    # shellcheck disable=SC2046
    set -- "$2" $(stat -c '%t %T' "$1" 2>/dev/null)
    [ $# -eq 3 ] || return 0
    mkdir -p "${1%/*}"
    mknod -m 0660 "$1" c "$((0x$2))" "$((0x$3))" 2>/dev/null || true
}

# A /dev with only what programs need, instead of the phone's: no partitions (/dev/block),
# no binder, kmsg, GPU, modem or sensor nodes.
ba_mount_dev() {
    _d="$1/dev"
    if ba_dev_is_host_bind "$1"; then
        if [ -n "$(ba_pids_rooted_under "$1")" ]; then
            ba_log "WARNING: $_d is still the phone's whole /dev; stop the chroot (Kill All) to switch to the minimal /dev"
            return 0
        fi
        for _s in "$_d/shm" "$_d/pts" "$_d"; do
            if ba_is_mounted "$_s"; then
                ba_make_private "$_s" || ba_die "cannot make $_s private"
                umount "$_s" 2>/dev/null || umount -l "$_s" || ba_die "cannot unmount old $_s"
            fi
        done
        ba_log "replaced the phone's /dev with a minimal /dev"
    fi
    ba_mount_at "$_d" -t tmpfs -o mode=0755,nosuid,noexec,size=1m tmpfs
    for _n in "null 1 3" "zero 1 5" "full 1 7" "random 1 8" "urandom 1 9" "tty 5 0" "ptmx 5 2"; do
        set -- $_n
        [ -e "$_d/$1" ] || mknod -m 0666 "$_d/$1" c "$2" "$3" || ba_die "mknod $_d/$1"
    done
    mkdir -p "$_d/net" "$_d/pts" "$_d/shm"
    [ -e "$_d/net/tun" ] || mknod -m 0666 "$_d/net/tun" c 10 200 2>/dev/null || true
    for _l in "fd /proc/self/fd" "stdin /proc/self/fd/0" "stdout /proc/self/fd/1" "stderr /proc/self/fd/2"; do
        set -- $_l
        [ -e "$_d/$1" ] || [ -L "$_d/$1" ] || ln -s "$2" "$_d/$1"
    done
    # The phone's pts, so terminals RyuHeart hands in keep their /dev/pts/N names.
    ba_mount_at "$_d/pts" -o bind /dev/pts
    if [ "$BA_DEV_HW" = 1 ]; then
        [ -d /dev/bus/usb ] && ba_mount_at "$_d/bus/usb" -o bind /dev/bus/usb
        # USB serial and USB video (UVC) nodes present now; re-entering picks up new ones. The
        # phone's own video nodes (camera, codecs) and /dev/rfkill (radios) stay out.
        for _h in /dev/ttyUSB* /dev/ttyACM*; do
            ba_mknod_like "$_h" "$_d/${_h#/dev/}"
        done
        for _h in /dev/video*; do
            case "$(readlink -f "/sys/class/video4linux/${_h#/dev/}/device" 2>/dev/null)" in
                */usb*) ba_mknod_like "$_h" "$_d/${_h#/dev/}" ;;
            esac
        done
    fi
}

# /proc, /sys, /dev, /dev/shm for the chroot at $1. /sys and /proc/sys are read-only (writable
# kernel knobs such as core_pattern, modprobe or uevent_helper run programs as full root
# outside the chroot); /proc/sys/net stays writable for ip_forward and other MITM tooling.
# Pass "noshm" as $2 to leave /dev/shm to the caller (Dark mode mounts it noswap).
ba_mount_pseudo() {
    ba_mount_at "$1/proc" -t proc proc
    ba_bind_ro "$1/proc/sys" "$1/proc/sys"
    ba_mount_at "$1/proc/sys/net" -o bind /proc/sys/net
    ba_bind_ro "$1/proc/sysrq-trigger" "$1/proc/sysrq-trigger"
    ba_bind_ro /sys "$1/sys"
    ba_mount_dev "$1"
    [ "$2" = noshm ] || ba_mount_at "$1/dev/shm" -t tmpfs -o mode=1777,nosuid,nodev tmpfs
}

# ba_run_in <root> [-u NAME] [-n] [-P] [-U SPEC] <command...>: ba_exec_in in a subshell, for scripts that
# carry on afterwards. Use it for every command run inside a chroot from outside: a plain
# `chroot $BA_MNT pacman -Qq` runs the chroot's own (replaceable) pacman as full phone root.
ba_run_in() {
    ( ba_exec_in "$@" )
}
