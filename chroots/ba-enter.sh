#!/system/bin/sh
# Enter the BlackArch/Kali/Alpine chroot (mounting it first if needed).
#
#   su -c sh /system_ext/bin/ba-enter.sh              login shell as root
#   su -c sh /system_ext/bin/ba-enter.sh pacman -Syu  run one command
#
# The phone's environment is not passed in: the chroot gets a clean environment.

SELF=$(readlink -f "$0")
. "${SELF%/*}/ba-common.sh"
ba_require_root
ba_global_ns "$SELF" "$@"

sh "${SELF%/*}/ba-mount.sh" || exit 1

CHROOT_SHELL="/bin/bash"
[ -x "$BA_MNT/bin/bash" ] || CHROOT_SHELL="/bin/sh"

# All chroots share Android's UTS namespace, so every prompt and xterm title showed the phone's
# hostname ("root@kali" even in BlackArch). Give each entry its own UTS namespace named after the
# profile (blackarch/kali/alpine/parrot); the phone's hostname is untouched.
if ! grep -qsw "$CHROOT" "$BA_MNT/etc/hosts"; then
    printf '127.0.1.1\t%s\n' "$CHROOT" >> "$BA_MNT/etc/hosts" 2>/dev/null || true
fi
ba_chroot() {
    if unshare -u true 2>/dev/null; then
        exec unshare -u /system/bin/sh -c 'hostname "$0" 2>/dev/null; exec chroot "$@"' "$CHROOT" "$BA_MNT" "$@"
    fi
    exec chroot "$BA_MNT" "$@"
}

if [ $# -eq 0 ]; then
    ba_chroot /usr/bin/env -i \
        "HOME=/root" \
        "TERM=${TERM:-xterm-256color}" \
        "LANG=C.UTF-8" \
        "SHELL=$CHROOT_SHELL" \
        "PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin" \
        "$CHROOT_SHELL" -l
else
    ba_chroot /usr/bin/env -i \
        "HOME=/root" \
        "TERM=${TERM:-xterm-256color}" \
        "LANG=C.UTF-8" \
        "SHELL=$CHROOT_SHELL" \
        "PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin" \
        "$@"
fi
