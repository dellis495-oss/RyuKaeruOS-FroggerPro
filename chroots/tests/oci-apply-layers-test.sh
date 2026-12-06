#!/system/bin/sh
# SPDX-License-Identifier: GPL-3.0-only
# Tests for oci-apply-layers.sh. Runs under toybox (Android), busybox and GNU tools.
#   sh oci-apply-layers-test.sh <path/to/oci-apply-layers.sh>

HELPER="$1"
[ -f "$HELPER" ] || { echo "usage: $0 <oci-apply-layers.sh>" >&2; exit 2; }
T=$(mktemp -d) || exit 2
T=$(cd "$T" && pwd -P)
trap 'rm -rf "$T"' EXIT
FAILED=0
GNU=0
tar --version 2>/dev/null | grep -q GNU && GNU=1

pass() { echo "PASS $1"; }
fail() { echo "FAIL $1: $2"; FAILED=1; }

# new_case NAME: fresh rootfs $R and scratch dir $C for this case.
new_case() { C="$T/$1"; R="$C/root"; mkdir -p "$R"; }
# layer NAME: tar.gz of directory $C/NAME into $C/NAME.tgz
layer() { (cd "$C/$1" && tar -czf "$C/$1.tgz" .) || { echo "cannot build layer $1" >&2; exit 2; }; }
apply() { sh "$HELPER" "$R" "$@" >"$C/out" 2>&1; }

new_case file_whiteout
mkdir -p "$C/l1/etc" "$C/l2/etc"; echo a >"$C/l1/etc/a"; echo b >"$C/l1/etc/b"; : >"$C/l2/etc/.wh.a"
layer l1; layer l2
if apply "$C/l1.tgz" "$C/l2.tgz" && [ ! -e "$R/etc/a" ] && [ -f "$R/etc/b" ] && [ ! -e "$R/etc/.wh.a" ]; then
    pass file_whiteout; else fail file_whiteout "$(cat "$C/out")"; fi

new_case dir_whiteout
mkdir -p "$C/l1/var/cache/x" "$C/l2/var/cache"; echo 1 >"$C/l1/var/cache/x/1"; : >"$C/l2/var/cache/.wh.x"
layer l1; layer l2
if apply "$C/l1.tgz" "$C/l2.tgz" && [ ! -e "$R/var/cache/x" ] && [ -d "$R/var/cache" ] && [ ! -e "$R/var/cache/.wh.x" ]; then
    pass dir_whiteout; else fail dir_whiteout "$(cat "$C/out")"; fi

new_case opaque_dir
mkdir -p "$C/l1/opt" "$C/l2/opt"; echo old >"$C/l1/opt/old"; echo new >"$C/l2/opt/new"; : >"$C/l2/opt/.wh..wh..opq"
layer l1; layer l2
if apply "$C/l1.tgz" "$C/l2.tgz" && [ ! -e "$R/opt/old" ] && [ -f "$R/opt/new" ] && [ ! -e "$R/opt/.wh..wh..opq" ]; then
    pass opaque_dir; else fail opaque_dir "$(cat "$C/out")"; fi

new_case order
mkdir -p "$C/l1" "$C/l2"; echo 1 >"$C/l1/f"; echo 2 >"$C/l2/f"
layer l1; layer l2
if apply "$C/l1.tgz" "$C/l2.tgz" && [ "$(cat "$R/f")" = 2 ]; then
    pass order; else fail order "$(cat "$C/out")"; fi

new_case symlink_escape
mkdir -p "$C/victim" "$C/l1" "$C/l2/link"; echo s >"$C/victim/secret"
ln -s "$C/victim" "$C/l1/link"; : >"$C/l2/link/.wh.secret"
layer l1; layer l2
if ! apply "$C/l1.tgz" "$C/l2.tgz" && [ -f "$C/victim/secret" ]; then
    pass symlink_escape; else fail symlink_escape "helper succeeded or victim deleted: $(cat "$C/out")"; fi

# A real rootfs layer lists megabytes of names. Android's mksh has no printf builtin, so any
# "printf ... "$list"" hits E2BIG (one argument > 128 KB) and must not silently skip whiteouts.
new_case large_layer
long=dddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddd
mkdir -p "$C/l1/etc" "$C/l2/etc" "$C/l2/$long"; echo a >"$C/l1/etc/a"; : >"$C/l2/etc/.wh.a"
i=0
while [ $i -lt 1600 ]; do : >"$C/l2/$long/file-number-$i"; i=$((i + 1)); done
layer l1; layer l2
if apply "$C/l1.tgz" "$C/l2.tgz" && [ ! -e "$R/etc/a" ] && [ -f "$R/$long/file-number-1599" ]; then
    pass large_layer; else fail large_layer "whiteout skipped or extract failed: $(cat "$C/out")"; fi

# Toybox lists symlinks as "name -> target" and hard links as "name link to target". Relative
# symlink targets with ".." are normal in a rootfs (Debian has etc/xdg/systemd/user -> ../../systemd/user).
new_case symlink_dotdot_target
mkdir -p "$C/l1/etc/xdg" "$C/l1/systemd"; ln -s ../../systemd "$C/l1/etc/xdg/sd"
echo x >"$C/l1/f"; ln "$C/l1/f" "$C/l1/h"
layer l1
if apply "$C/l1.tgz" && [ -L "$R/etc/xdg/sd" ] && [ -f "$R/h" ] && [ -d "$R/systemd" ]; then
    pass symlink_dotdot_target; else fail symlink_dotdot_target "$(cat "$C/out")"; fi

# Docker images ship dev/null, dev/tty, ... as character devices. An unprivileged user (RyuHeart's
# rootless PRoot path) cannot create them, and PRoot binds the host /dev over them anyway.
if [ "$(id -u)" != 0 ] && command -v python3 >/dev/null 2>&1; then
    new_case rootless_device_nodes
    python3 - "$C/dev.tgz" <<'PYEOF' || { echo "cannot build device layer" >&2; exit 2; }
import io, sys, tarfile
with tarfile.open(sys.argv[1], "w:gz") as t:
    d = tarfile.TarInfo("dev"); d.type = tarfile.DIRTYPE; d.mode = 0o755; t.addfile(d)
    n = tarfile.TarInfo("dev/null"); n.type = tarfile.CHRTYPE; n.devmajor = 1; n.devminor = 3; n.mode = 0o666; t.addfile(n)
    data = b"x\n"; f = tarfile.TarInfo("etc/f"); f.size = len(data); t.addfile(f, io.BytesIO(data))
PYEOF
    if ! tar --exclude=x -tzf "$C/dev.tgz" >/dev/null 2>&1; then
        echo "SKIP rootless_device_nodes (this tar has no --exclude)"
    elif apply "$C/dev.tgz" && [ -f "$R/etc/f" ] && [ ! -e "$R/dev/null" ] && [ -d "$R/dev" ]; then
        pass rootless_device_nodes; else fail rootless_device_nodes "$(cat "$C/out")"; fi
else
    echo "SKIP rootless_device_nodes (needs a non-root user and python3)"
fi

new_case missing_layer
mkdir -p "$C/l1"; echo x >"$C/l1/x"; layer l1
if ! apply "$C/l1.tgz" "$C/nope.tgz"; then pass missing_layer; else fail missing_layer "helper succeeded"; fi

if [ "$GNU" = 1 ]; then
    new_case dotdot_entry
    mkdir -p "$C/in/sub"; echo e >"$C/in/escape"
    (cd "$C/in/sub" && tar -czPf "$C/evil.tgz" ../escape) 2>/dev/null
    rm -f "$C/in/escape"
    # Extracting ../escape relative to $R would land at $C/escape.
    if ! apply "$C/evil.tgz" && [ ! -e "$C/escape" ]; then
        pass dotdot_entry; else fail dotdot_entry "helper succeeded or escape created: $(cat "$C/out")"; fi

    new_case absolute_entry
    mkdir -p "$C/abs"; echo a >"$C/abs/file"
    tar -czPf "$C/abs.tgz" "$C/abs/file" 2>/dev/null
    before=$(ls -A "$R")
    if ! apply "$C/abs.tgz" && [ "$(ls -A "$R")" = "$before" ]; then
        pass absolute_entry; else fail absolute_entry "helper succeeded or rootfs changed: $(cat "$C/out")"; fi
else
    echo "SKIP dotdot_entry (needs GNU tar)"
    echo "SKIP absolute_entry (needs GNU tar)"
fi

if [ "$FAILED" = 0 ]; then echo "ALL OK"; exit 0; fi
exit 1
