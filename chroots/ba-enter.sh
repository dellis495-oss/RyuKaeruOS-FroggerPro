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
# hostname ("root@kali" even in BlackArch). Each entry gets its own UTS namespace named after the
# profile (blackarch/kali/alpine/parrot, kaeru-chroot-exec -u); the phone's hostname is untouched.
if ! grep -qsw "$CHROOT" "$BA_MNT/etc/hosts"; then
    printf '127.0.1.1\t%s\n' "$CHROOT" >> "$BA_MNT/etc/hosts" 2>/dev/null || true
fi
# Enter through kaeru-chroot-exec (see ba_exec_in): root inside keeps what package managers and
# network tools need but loses the capabilities that reach the phone outside the chroot.
#   BA_NETNS=1      run in a private network namespace (loopback only): airgapped tools
#   BA_PRIVILEGED=1 keep full root (only for something that must mount or load modules)
#   BA_USER=UID:GID[:G1,G2...]  run as that user (kaeru-chroot-exec -U) instead of root
#   BA_HOME=/path   HOME inside the chroot (default /root)
ba_chroot() {
    _f=""
    [ "${BA_NETNS:-0}" = 1 ] && _f="$_f -n"
    [ "${BA_PRIVILEGED:-0}" = 1 ] && _f="$_f -P"
    # shellcheck disable=SC2086
    if [ -n "${BA_USER:-}" ]; then
        ba_exec_in "$BA_MNT" -u "$CHROOT" $_f -U "$BA_USER" "$@"
    else
        ba_exec_in "$BA_MNT" -u "$CHROOT" $_f "$@"
    fi
}
HOME_DIR="${BA_HOME:-/root}"

if [ $# -eq 0 ]; then
    ba_chroot /usr/bin/env -i \
        "HOME=$HOME_DIR" \
        "TERM=${TERM:-xterm-256color}" \
        "LANG=C.UTF-8" \
        "SHELL=$CHROOT_SHELL" \
        "PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin" \
        "$CHROOT_SHELL" -l
else
    ba_chroot /usr/bin/env -i \
        "HOME=$HOME_DIR" \
        "TERM=${TERM:-xterm-256color}" \
        "LANG=C.UTF-8" \
        "SHELL=$CHROOT_SHELL" \
        "PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin" \
        "$@"
fi
