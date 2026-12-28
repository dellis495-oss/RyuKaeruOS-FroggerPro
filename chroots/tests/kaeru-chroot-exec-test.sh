#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-only
# Phone test for `kaeru-chroot-exec -U`: cross-compiles the helper with the tree's clang and
# bionic, pushes it with the chroot scripts, enters the Alpine chroot as uid 2990 and checks the
# result. Runs on the host (needs adb and a built tree's bionic); the phone needs root.
#   sh chroots/tests/kaeru-chroot-exec-test.sh
# Only Alpine is touched, never BlackArch or Kali. Set ADB_SERIAL; override TREE if needed.

SERIAL="${ADB_SERIAL:?set ADB_SERIAL to the phone (see adb devices)}"
HERE=$(cd "$(dirname "$0")/.." && pwd -P)
TREE="${TREE:-$(cd "$HERE/../../../.." 2>/dev/null && pwd -P)}"
O="$TREE/out/soong/.intermediates/bionic/libc"
CL="$TREE/prebuilts/clang/host/linux-x86/clang-r596125/bin/clang"
D=/data/local/tmp/kaeru-exec-test
T=$(mktemp -d) || exit 2
FAILED=0
# adb_su CMD: run CMD in a root shell on the phone. It travels on stdin, so no layer of quoting
# (adb, the phone shell, su) touches it.
adb_su() { printf '%s\n' "$1" | adb -s "$SERIAL" shell su -c sh; }
cleanup() {
    adb_su "CHROOT=alpine sh $D/ba-umount.sh; rm -rf $D" >/dev/null 2>&1
    rm -rf "$T"
}
trap cleanup EXIT

pass() { echo "PASS $1"; }
fail() { echo "FAIL $1: $2"; FAILED=1; }
# check NAME EXPECTED ACTUAL
check() { if [ "$3" = "$2" ]; then pass "$1"; else fail "$1" "expected '$2', got '$3'"; fi; }

# --- build the helper for the phone ------------------------------------------------------------
"$CL" --target=aarch64-linux-android36 -nostdlib -nostdinc \
    -isystem "$TREE/bionic/libc/include" -isystem "$TREE/bionic/libc/kernel/uapi" \
    -isystem "$TREE/bionic/libc/kernel/uapi/asm-arm64" \
    -isystem "$TREE/bionic/libc/kernel/android/uapi" \
    -isystem "$("$CL" -print-resource-dir)/include" \
    -Wall -Wextra -Werror -O2 -fPIE -pie \
    "$O/crtbegin_dynamic/android_arm64_armv8-a/crtbegin_dynamic.o" "$HERE/kaeru_chroot_exec.c" \
    "$O/libc/android_arm64_armv8-a_shared_current/libc.so" \
    "$O/crtend_android/android_arm64_armv8-a/crtend_android.o" \
    -Wl,-dynamic-linker,/system/bin/linker64 -fuse-ld=lld -o "$T/kaeru-chroot-exec" \
    || { echo "FAIL compile"; exit 1; }
pass compile

# --- push ---------------------------------------------------------------------------------------
for f in ba-common.sh ba-enter.sh ba-mount.sh ba-umount.sh; do cp -L "$HERE/$f" "$T/$f"; done
adb_su "mkdir -p $D" || { echo "FAIL no root on $SERIAL"; exit 1; }
for f in kaeru-chroot-exec ba-common.sh ba-enter.sh ba-mount.sh ba-umount.sh; do
    adb -s "$SERIAL" push "$T/$f" "$D/$f" >/dev/null || { echo "FAIL push $f"; exit 1; }
done
adb_su "chmod 0755 $D/kaeru-chroot-exec; chmod 0644 $D/*.sh; rm -f /data/local/chroots/alpine/etc/kaeru-test" >/dev/null

# in_alpine <UID:GID:GROUPS> <sh -c script>: run the script inside Alpine through ba-enter.sh.
in_alpine() {
    adb_su "CHROOT=alpine BA_EXEC=$D/kaeru-chroot-exec BA_USER=$1 BA_HOME=/tmp sh $D/ba-enter.sh /bin/sh -c '$2' 2>&1; echo rc_outer=\$?" | grep -v '^rc_outer='; return 0
}
U=2990:2990:3003

check uid 2990 "$(in_alpine $U 'id -u' | tr -d '\r')"
check groups "2990 3003" "$(in_alpine $U 'id -G' | tr -d '\r')"
check capeff 0000000000000000 "$(in_alpine $U 'grep CapEff /proc/self/status' | tr -d '\r' | awk '{print $2}')"
check capbnd 0000000000000000 "$(in_alpine $U 'grep CapBnd /proc/self/status' | tr -d '\r' | awk '{print $2}')"
check capprm 0000000000000000 "$(in_alpine $U 'grep CapPrm /proc/self/status' | tr -d '\r' | awk '{print $2}')"
check capinh 0000000000000000 "$(in_alpine $U 'grep CapInh /proc/self/status' | tr -d '\r' | awk '{print $2}')"
check capamb 0000000000000000 "$(in_alpine $U 'grep CapAmb /proc/self/status' | tr -d '\r' | awk '{print $2}')"
check nonewprivs 1 "$(in_alpine $U 'grep NoNewPrivs /proc/self/status' | tr -d '\r' | awk '{print $2}')"
check home /tmp "$(in_alpine $U 'echo $HOME' | tr -d '\r')"
check ping_loopback rc=0 "$(in_alpine $U 'ping -c1 127.0.0.1 >/dev/null 2>&1; echo rc=$?' | tr -d '\r')"
out=$(in_alpine $U 'echo x > /etc/kaeru-test; echo rc=$?' | tr -d '\r')
case "$out" in
    *rc=1*) pass write_etc_denied ;;
    *rc=0*) fail write_etc_denied "write succeeded" ;;
    *) fail write_etc_denied "no clear result: $out" ;;
esac
adb_su "rm -f /data/local/chroots/alpine/etc/kaeru-test" >/dev/null 2>&1
check root_still_root 0 "$(adb_su "CHROOT=alpine BA_EXEC=$D/kaeru-chroot-exec sh $D/ba-enter.sh /bin/sh -c 'id -u' 2>&1" | tr -d '\r')"

# Usage errors exit 2 before anything is entered.
G33=$(seq -s, 1 33)
for bad in "1:2:3,,4" "1:2:$G33" "1:1 -P" "abc:1" "1" "1:" "1:2:" "1:2:x" "99999999999:1" "4294967295:1" "-1:1" " 1:1"; do
    case "$bad" in
        *" -P") set -- -U "${bad% -P}" -P ;;
        *) set -- -U "$bad" ;;
    esac
    q=""; for a in "$@"; do q="$q '$a'"; done
    rc=$(adb_su "$D/kaeru-chroot-exec $q /data/local/chroots/alpine /bin/true >/dev/null 2>&1; echo \$?" | tr -d '\r')
    check "usage_exit2 [$bad]" 2 "$rc"
done

# Fallback path of ba_exec_in: no helper means -U is refused, never run as root.
out=$(adb_su "CHROOT=alpine BA_EXEC=$D/missing BA_USER=$U sh $D/ba-enter.sh /bin/sh -c 'id -u' 2>&1" | tr -d '\r')
case "$out" in
    *"refusing to run as root"*) pass fallback_refuses_U ;;
    *) fail fallback_refuses_U "$out" ;;
esac

adb_su "CHROOT=alpine sh $D/ba-umount.sh" >/dev/null 2>&1
[ "$FAILED" = 0 ] && echo "ALL PASS" || echo "SOME FAILED"
exit "$FAILED"
