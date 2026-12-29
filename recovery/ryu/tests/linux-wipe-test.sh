#!/bin/bash
# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: GPL-3.0-only
# Host tests for kaeru-linux-wipe.sh, in a stand-in root like burn-test.sh. Never as root.
set -u
[ "$(id -u)" != 0 ] || { echo "linux-wipe-test: refusing to run as root" >&2; exit 1; }
here=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
SCRIPT=$here/../kaeru-linux-wipe.sh
BURN=$here/../../kaeru-burn-wipe.sh
work=$(readlink -f "$(mktemp -d "${WORK:-/tmp}/lwipe.XXXXXX")"); trap 'rm -rf -- "$work"' EXIT
sh_bin=${BURN_SHELL:-$(command -v mksh || command -v bash)}
REAL_PATH=$PATH; fails=0 checks=0 n=0
ok() { checks=$((checks + 1)); if "${@:2}"; then echo "ok   $1"; else echo "FAIL $1"; fails=$((fails + 1)); fi; }
not() { ! "$@"; }
logged() { grep -qE -- "$1" "$R/log"; }
line() { grep -nE -m1 -- "$1" "$R/log" | cut -d: -f1; }
before() { local a b; a=$(line "$1") b=$(line "$2"); [ -n "$a" ] && [ -n "$b" ] && [ "$a" -lt "$b" ]; }
stub() { printf '#!/bin/bash\nR=%q\nPATH=%q\n%s\n' "$R" "$REAL_PATH" "$2" > "$R/stubs/$1"; chmod +x "$R/stubs/$1"; }
part() { # block name sectors dev
    local d=$R/sys/devices/$1; mkdir -p "$d"
    printf 'DEVNAME=%s\nPARTNAME=%s\n' "$1" "$2" > "$d/uevent"; echo 1 > "$d/partition"; echo "$3" > "$d/size"; echo "$4" > "$d/dev"
    ln -s "$d" "$R/sys/class/block/$1"; printf 'old data' > "$R/dev/block/$1"; ln -sfn "$R/dev/block/$1" "$R/dev/block/by-name/$2"
}
boot() { # block cmdline
    { printf 'ANDROID!'; head -c 36 /dev/zero; printf '%s' "$2"; head -c 8192 /dev/zero; } | head -c 8000 > "$R/dev/block/$1"; printf TAIL >> "$R/dev/block/$1"
}
new_root() { # active slot index
    n=$((n + 1)); R=$work/$n; mkdir -p "$R"/{stubs,dev/block/by-name,sys/class/block,proc/self}
    : > "$R/.kaeru-burn-test-root"; : > "$R/log"; : > "$R/proc/self/mountinfo"; echo "$1" > "$R/active"
    part sda13 userdata 355663872 8:13; part sda14 ryu_linux 115343360 8:14; part sde1 boot_a 196608 8:65; part sde2 boot_b 196608 8:66
    boot sde1 bootconfig; boot sde2 "quiet pmos_root_uuid=5"
    stub ryu-slot 'case $1 in get-active) [ ! -e "$R/get-fails" ] || exit 1; cat "$R/active" ;;
set-active) echo "slot $2" >> "$R/log"; [ ! -e "$R/set-fails" ] || exit 1; [ -e "$R/set-lies" ] || echo "$2" > "$R/active" ;; *) exit 9 ;; esac'
    stub blkdiscard 't=$(readlink -f "$1"); case $t in "$R"/*) ;; *) echo "ESCAPE $t" >> "$R/log"; exit 9 ;; esac
echo "discard ${t##*/}" >> "$R/log"; [ ! -e "$R/discard-fails" ]'
    stub dd 'o=; for a; do case $a in of=/dev/null) ;; of="$R"/*) o=$(readlink -f "${a#of=}") ;; of=*) echo "ESCAPE $a" >> "$R/log"; exit 9 ;; esac; done
[ -z "$o" ] || { echo "write ${o##*/}" >> "$R/log"; [ ! -e "$R/write-fails" ] || exit 1; }
exec dd "$@"'
    stub umount 'echo "umount $1" >> "$R/log"; [ ! -e "$R/umount-fails" ]'
}
run() { env KAERU_BURN_TEST_ROOT="$R" PATH="$R/stubs:$REAL_PATH" "$sh_bin" "$SCRIPT" "$@" > "$R/out" 2>&1; rc=$?; }
last() { tail -n 1 "$R/out"; }
nothing_written() { not logged 'write|discard|slot'; }
refused() { ok "$1: refused" [ "$rc" = 2 ]; ok "$1: nothing changed" nothing_written; ok "$1: says so" grep -q "Nothing was erased" "$R/out"; }

new_root 1; run
ok "slot B active: succeeds" [ "$rc" = 0 ]
ok "Android's slot is made active before anything is erased" before '^slot 0' '^(discard|write)'
ok "and stays active" [ "$(cat "$R/active")" = 0 ]
ok "erases Linux" logged '^discard sda14'
ok "Linux's filesystem start is blank" [ "$(head -c 4096 "$R/dev/block/sda14" | tr -d '\0' | wc -c)" = 0 ]
ok "Linux's boot header is blank, so updates are allowed again" [ "$(head -c 4096 "$R/dev/block/sde2" | tr -d '\0' | wc -c)" = 0 ]
ok "only the header of that slot is written" [ "$(tail -c 4 "$R/dev/block/sde2")" = TAIL ]
ok "Android's boot and data are untouched" not logged '(discard|write) (sda13|sde1)'
ok "last line is for the screen" [ "$(last)" = "Linux was erased." ]

new_root 0; run
ok "slot A active: succeeds without a switch" eval '[ "$rc" = 0 ] && not logged "^slot"'
new_root 0; boot sde1 "pmos_root_uuid=5"; boot sde2 bootconfig; run
ok "Linux in slot A: slot B becomes active" [ "$rc $(cat "$R/active")" = "0 1" ]

new_root 1; run --check
ok "--check succeeds" [ "$rc" = 0 ]; ok "--check writes nothing" nothing_written
new_root 1; boot sde1 "root=/dev/x"; run; refused "no Android slot"
new_root 1; head -c 8192 /dev/zero > "$R/dev/block/sde1"; run; refused "empty other slot"
new_root 0; boot sde2 bootconfig; run; refused "no Linux slot"
new_root 1; rm "$R/dev/block/by-name/ryu_linux" "$R/sys/class/block/sda14"; run; refused "no Linux partition"
new_root 1; part sda15 ryu_linux 115343360 8:15; run; refused "two Linux partitions"
new_root 1; ln -sfn "$R/dev/block/sda13" "$R/dev/block/by-name/ryu_linux"; run; refused "link to another partition"
new_root 1; ln -sfn "$R/dev/block/sda13" "$R/dev/block/by-name/boot_b"; run; refused "boot link to another partition"
new_root 1; echo 5 > "$R/sys/devices/sda14/size"; run; refused "unknown size"
new_root 0; echo 94371840 > "$R/sys/devices/sda14/size"; run; ok "45 GiB layout is accepted" [ "$rc" = 0 ]
new_root 1; : > "$R/get-fails"; run; refused "active slot unreadable"
for f in set-fails set-lies; do
    new_root 1; : > "$R/$f"; run
    ok "$f: refused" [ "$rc" = 2 ]; ok "$f: nothing erased" not logged 'write|discard'
done
new_root 0; : > "$R/write-fails"; run
ok "failed write: error" [ "$rc" = 1 ]; ok "failed write: not called erased" not grep -q "Linux was erased" "$R/out"
new_root 0; : > "$R/discard-fails"; run
ok "no discard: person is told" eval '[ "$rc" = 0 ] && last | grep -q "old data may still be readable"'
new_root 0; echo "1 1 8:14 / /mnt/linux rw - ext4 x rw" > "$R/proc/self/mountinfo"; : > "$R/umount-fails"; run
ok "mounted and stuck: error, not erased" eval '[ "$rc" = 1 ] && not logged "write|discard"'
new_root 0; rm "$R/.kaeru-burn-test-root"; run; ok "refuses a directory that is not a test root" eval '[ "$rc" != 0 ] && [ ! -s "$R/log" ]'
body() { sed -n '/^erase() {/,/^}/p' "$1"; }
ok "erase() is the same as Burn's" [ -n "$(body "$BURN")" -a "$(body "$SCRIPT" 2>/dev/null)" = "$(body "$BURN")" ]
ok "nothing outside the test directory was a target" not grep -hq ESCAPE "$work"/*/log
echo "linux wipe tests: $checks checks, $fails failed"
[ "$fails" = 0 ]
