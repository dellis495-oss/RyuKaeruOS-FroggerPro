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

if [ $# -eq 0 ]; then
    exec chroot "$BA_MNT" /usr/bin/env -i \
        "HOME=/root" \
        "TERM=${TERM:-xterm-256color}" \
        "LANG=C.UTF-8" \
        "SHELL=$CHROOT_SHELL" \
        "PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin" \
        "$CHROOT_SHELL" -l
else
    exec chroot "$BA_MNT" /usr/bin/env -i \
        "HOME=/root" \
        "TERM=${TERM:-xterm-256color}" \
        "LANG=C.UTF-8" \
        "SHELL=$CHROOT_SHELL" \
        "PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin" \
        "$@"
fi
