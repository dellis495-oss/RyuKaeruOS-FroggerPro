#!/bin/bash
# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: GPL-3.0-only
# Host tests for kaeru-burn and its recovery half, kaeru-burn-wipe. Run by run-host-tests.sh.
#
# Everything happens in a throwaway directory that stands in for /. Every command that could change
# something is a stub in it, the scripts refuse to start otherwise, and the stubs for dd, rm, find
# and blkdiscard report any path outside that directory as ESCAPE, which fails the test.
set -u
[ "$(id -u)" != 0 ] || { echo "burn-test: refusing to run as root" >&2; exit 1; }

here=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
MODES_DIR=${MODES_DIR:-$(dirname -- "$here")}
BURN=$MODES_DIR/kaeru-burn.sh
WIPE=$MODES_DIR/../recovery/kaeru-burn-wipe.sh
work=$(mktemp -d "${WORK:-/tmp}/burn.XXXXXX")
work=$(readlink -f "$work")
[ -n "${WORK:-}" ] || trap 'rm -rf -- "$work"' EXIT
sh_bin=${BURN_SHELL:-$(command -v mksh || command -v bash)}
REAL_PATH=$PATH
fails=0
checks=0
n=0

ok() { checks=$((checks + 1)); if "${@:2}"; then echo "ok   $1"; else echo "FAIL $1"; fails=$((fails + 1)); fi; }
logged() { grep -qE -- "$1" "$R/log"; }
not() { ! "$@"; }
said() { grep -qF -- "$1" "$R/out"; }
line() { grep -nE -m1 -- "$1" "$R/log" | cut -d: -f1; }
before() { local a b; a=$(line "$1") b=$(line "$2"); [ -n "$a" ] && [ -n "$b" ] && [ "$a" -lt "$b" ]; }

stub() { printf '#!/bin/bash\nR=%q\nPATH=%q\n%s\n' "$R" "$REAL_PATH" "$2" > "$R/stubs/$1"; chmod +x "$R/stubs/$1"; }

part() { # disk block name sectors major:minor
    local d=$R/sys/devices/$1/$2
    mkdir -p "$d/holders"
    printf 'DEVNAME=%s\nPARTNAME=%s\n' "$2" "$3" > "$d/uevent"
    echo 1 > "$d/partition"; echo "$4" > "$d/size"; echo "$5" > "$d/dev"
    ln -s "$d" "$R/sys/class/block/$2"
    printf 'old data' > "$R/dev/block/$2"
    ln -sfn "$R/dev/block/$2" "$R/dev/block/by-name/$3"
}

dm() { # block name sectors major:minor
    local d=$R/sys/devices/virtual/$1
    mkdir -p "$d/dm" "$d/holders"
    echo "$2" > "$d/dm/name"; echo "$3" > "$d/size"; echo "$4" > "$d/dev"; : > "$d/uevent"
    ln -s "$d" "$R/sys/class/block/$1"
    printf 'old data' > "$R/dev/block/$1"
}

new_root() {
    n=$((n + 1)); R=$work/$n
    mkdir -p "$R"/{stubs,system_ext/bin,dev/block/by-name,sys/class/block,sys/power,proc/self} \
        "$R"/data/{media/0/DCIM,misc/vold/user_keys/ce,misc_ce/0/vold,system,system_de/0/spblob} \
        "$R"/metadata/{vold/metadata_encryption/key,ota}
    : > "$R/.kaeru-burn-test-root"; : > "$R/log"; : > "$R/proc/self/mountinfo"; : > "$R/lpdump"
    echo photo > "$R/data/media/0/DCIM/a.jpg"
    for k in metadata/vold/metadata_encryption/key/encrypted_key data/misc/vold/user_keys/ce/key \
        data/misc_ce/0/vold/key data/system/locksettings.db data/system_de/0/spblob/x.spblob; do echo secret > "$R/$k"; done
    head -c 4096 /dev/zero > "$R/dev/block/misc"; printf slotdata | dd of="$R/dev/block/misc" bs=1 seek=2048 conv=notrunc 2>/dev/null
    ln -s "$R/dev/block/misc" "$R/dev/block/by-name/misc"
    part sda sda12 metadata 131072 8:12
    part sda sda13 userdata 355663872 8:13
    part sda sda14 ryu_linux 115343360 8:14

    stub service '[ "$1 $2" = "call recovery" ] || exit 1
echo "service $3" >> "$R/log"
[ ! -e "$R/arm-fails" ] || exit 0
[ "$3" != 4 ] || [ ! -e "$R/clear-fails" ] || exit 0
m=$R/dev/block/misc
dd if=/dev/zero of="$m" bs=2048 count=1 conv=notrunc 2>/dev/null
[ "$3" != 4 ] || exit 0
[ ! -e "$R/arm-garbled" ] || set -- "$1" "$2" "$3" "$4" --wipe_data
printf boot-recovery | dd of="$m" conv=notrunc 2>/dev/null
printf "recovery\n%s\n" "$5" | dd of="$m" bs=1 seek=64 conv=notrunc 2>/dev/null'
    stub dd 'for a in "$@"; do case $a in of=/dev/null) ;; of="$R"/*) ;; of=*) echo "ESCAPE dd $a" >> "$R/log"; exit 9 ;; esac; done
case " $* " in *" if=/dev/zero bs=1048576 "*)
    t=$(readlink /proc/$$/fd/1); c="$*"; c=${c##*count=}; c=${c%% *}
    case $t in "$R"/*) ;; *) echo "ESCAPE dd $t" >> "$R/log"; exit 9 ;; esac
    echo "zero ${t##*/} $c" >> "$R/log"
    [ ! -e "$R/zero-hangs" ] || sleep 300
    [ ! -e "$R/zero-fails" ]; exit ;;
esac
case " $* " in *" if=/dev/zero of="*) echo "blank $*" | sed "s|$R||" >> "$R/log" ;; esac
exec dd "$@"'
    stub blkdiscard 'for t; do :; done; t=$(readlink -f "$t")
case $t in "$R"/*) ;; *) echo "ESCAPE blkdiscard $t" >> "$R/log"; exit 9 ;; esac
case $1 in -s) o=" -s" ;; *) o= ;; esac
echo "discard$o ${t##*/}" >> "$R/log"
[ -z "$o" ] || [ -e "$R/secure-discard" ]'
    stub rm 'for a; do case $a in -*|"$R"/*) ;; *) echo "ESCAPE rm $a" >> "$R/log"; exit 9 ;; esac; done; exec rm "$@"'
    stub find 'case $1 in "$R"/*) ;; *) echo "ESCAPE find $1" >> "$R/log"; exit 9 ;; esac
case " $* " in *" -delete "*) echo "delete ${1#"$R"}" >> "$R/log" ;; esac; exec find "$@"'
    stub secdiscard 'shift; for f; do case $f in "$R"/*) echo "key ${f#"$R"}" >> "$R/log"; [ -e "$R/secdiscard-fails" ] || rm -f "$f" ;; *) echo "ESCAPE $f" >> "$R/log" ;; esac; done'
    stub stat 't=$(readlink -f /proc/self/fd/0); d=$(cat "$R/sys/class/block/${t##*/}/dev")
[ ! -e "$R/swapped" ] || d=8:99
printf "%x:%x\n" "${d%:*}" "${d#*:}"'
    stub umount 'echo "umount $1" >> "$R/log"; [ ! -e "$R/umount-fails" ] || exit 1
awk -v m="$1" "\$5 != m" "$R/proc/self/mountinfo" > "$R/mi"; mv "$R/mi" "$R/proc/self/mountinfo"'
    stub losetup 'echo "losetup $1 ${2##*/}" >> "$R/log"; rm -rf "$R/sys/class/block/${2##*/}" "$R/sys/devices/virtual/${2##*/}"'
    stub dmctl 'echo "dmctl $*" >> "$R/log"'
    stub lpdump 'cat "$R/lpdump"'
    stub getprop 'echo running'
    stub cmd 'echo "notify ${*: -1}" >> "$R/log"'
    stub setprop 'echo "setprop $*" >> "$R/log"'
    stub reboot 'echo "reboot $*" >> "$R/log"'
    for t in kaeru-vault kaeru-compartment kaeru-mode; do
        stub "$t" "echo \"$t \$*\" >> \"\$R/log\"; [ ! -e \"\$R/$t-hangs\" ] || sleep 300; [ ! -e \"\$R/$t-fails\" ]"
        mv "$R/stubs/$t" "$R/system_ext/bin/$t"
    done
}

run_script() {
    env KAERU_BURN_TEST_ROOT="$R" KAERU_BURN_TEST_WAIT=0 KAERU_BURN_TEST_LIMIT="${LIMIT:-}" \
        PATH="$R/stubs:$REAL_PATH" "$sh_bin" "$@" > "$R/out" 2>&1
    rc=$?
}
burn() { run_script "$BURN" run "$@"; }
wipe() { run_script "$WIPE"; }
zeroed() { awk -v b="$1" '$1 == "zero" && $2 == b { s += $3 } END { print s + 0 }' "$R/log"; }
no_escape() { ! grep -h ESCAPE "$work"/*/log; }
untouched() { [ "$(zeroed "$1")" = 0 ] && not logged "discard.* $1\$"; }
reset_last() { [ "$(grep -vE '^notify' "$R/log" | tail -n 3 | tr '\n' ';')" = "service 5;setprop sys.powerctl reboot,recovery;reboot recovery;" ]; }

echo "== a normal burn"
new_root; burn
ok "succeeds" [ "$rc" = 0 ]
ok "arms before anything is deleted" before 'service 3' 'kaeru-vault shred-all'
ok "deletes before Linux" before 'delete /data/media' 'zero sda14'
ok "wipes Linux before the keys" before 'discard sda14' '^key '
ok "resets last" reset_last
ok "overwrites exactly 55 GiB" [ "$(zeroed sda14)" = 56320 ]
ok "internal storage is empty" [ -z "$(ls -A "$R/data/media")" ]
ok "no key file is left" [ -z "$(find "$R/metadata/vold" "$R/data/misc" "$R/data/misc_ce" "$R/data/system" "$R/data/system_de" -type f)" ]
ok "says Linux was erased" said "Linux erased."
ok "keeps the phone awake" grep -q kaeru_burn "$R/sys/power/wake_lock"
ok "other partitions are not written" [ "$(cat "$R/dev/block/sda13" "$R/dev/block/sda12")" = "old dataold data" ]

new_root; echo 94371840 > "$R/sys/devices/sda/sda14/size"; burn
ok "45 GiB layout: overwrites exactly 45 GiB" [ "$(zeroed sda14)" = 46080 ]

new_root; : > "$R/secure-discard"; burn
ok "a secure discard replaces the overwrite" [ "$rc $(zeroed sda14)" = "0 0" ]

echo "== arming fails"
new_root; : > "$R/arm-fails"; burn
ok "stops with an error" [ "$rc" = 1 ]
ok "deletes nothing" not logged 'kaeru-|delete|key |zero|discard|setprop|reboot|service 5'
ok "says nothing was erased" said "Nothing was erased"
requested() { [ "$(head -c 13 "$R/dev/block/misc" | tr -d '\000')" = boot-recovery ]; }
new_root; : > "$R/arm-garbled"; burn
ok "a request that does not read back is withdrawn" not requested
ok "then nothing was erased or is pending" said "Nothing was erased"
ok "and nothing is deleted" not logged 'kaeru-|delete|key |zero|discard|setprop|reboot|service 5'
ok "slot data stays" grep -q slotdata "$R/dev/block/misc"
new_root; : > "$R/arm-garbled"; : > "$R/clear-fails"; burn
ok "a request that cannot be withdrawn is an error" [ "$rc" = 1 ]
ok "and the person is warned about the next restart" said "may still erase itself at the next restart"
new_root; rm -f "$R/dev/block/by-name/misc"; burn
ok "an unreadable request is not called withdrawn" said "may still erase itself at the next restart"
new_root; : > "$R/arm-fails"; burn --silent
ok "duress goes on anyway" logged 'zero sda14'

echo "== duress"
new_root; burn --silent
ok "destroys the keys first" before '^key ' 'kaeru-vault'
ok "shows nothing" not logged '^notify'
ok "resets last" reset_last

echo "== steps that fail or hang"
new_root; : > "$R/kaeru-vault-fails"; : > "$R/kaeru-compartment-fails"; burn
ok "failed deletions still reach the reset" reset_last
ok "and are reported" said "Not finished:"
ok "and are not a success" [ "$rc" = 1 ]
new_root; : > "$R/kaeru-mode-hangs"; LIMIT=2 burn
ok "a hanging deletion still reaches the reset" reset_last
new_root; : > "$R/secdiscard-fails"; burn
ok "keys are overwritten and removed without secdiscard" [ ! -e "$R/metadata/vold/metadata_encryption/key/encrypted_key" ]

refused() { # name, reason
    ok "$1: Linux is not written" untouched sda14
    ok "$1: says why" said "Linux was NOT erased: $2"
    ok "$1: not a success, but Android is reset" [ "$rc" = 1 ]
    ok "$1: resets last" reset_last
}
echo "== Linux targets that must be refused"
new_root; sed -i s/ryu_linux/ryu_linuxx/ "$R/sys/devices/sda/sda14/uevent"; burn; refused "wrong name" "the ryu_linux link"
new_root; echo 115343361 > "$R/sys/devices/sda/sda14/size"; burn; refused "unknown size" "sda14 has an unknown size"
new_root; part sda sda15 ryu_linux 115343360 8:15; burn; refused "two partitions of that name" "2 partitions"
new_root; ln -sfn "$R/dev/block/sda13" "$R/dev/block/by-name/ryu_linux"; burn; refused "link to another partition" "the ryu_linux link leads somewhere else"
ok "link to another partition: that one is not written" untouched sda13
new_root; rm "$R/sys/devices/sda/sda14/partition"; burn; refused "whole disk" "sda14 is not a partition"
new_root; rm -r "$R/sys/class/block/sda14" "$R/sys/devices/sda/sda14"; part sdb sda14 ryu_linux 115343360 8:14; burn; refused "another disk" "sda14 is not on the same disk"
new_root; : > "$R/swapped"; burn; refused "device swapped after the check" "sda14 changed while"
new_root; echo "1 1 8:14 / /mnt/linux rw - ext4 x rw" > "$R/proc/self/mountinfo"; : > "$R/umount-fails"; burn; refused "mounted and stuck" "sda14 is still in use"

echo "== Linux in use"
new_root
echo "1 1 7:8 / /data/local/chroots/.ryu_linux rw - ext4 x rw" > "$R/proc/self/mountinfo"
echo "2 1 8:13 / /data rw - f2fs x rw" >> "$R/proc/self/mountinfo"
mkdir -p "$R/sys/devices/virtual/loop1/loop" "$R/sys/devices/virtual/loop1/holders"
echo 7:8 > "$R/sys/devices/virtual/loop1/dev"; echo /dev/block/sda14 > "$R/sys/devices/virtual/loop1/loop/backing_file"
ln -s "$R/sys/devices/virtual/loop1" "$R/sys/class/block/loop1"
burn
ok "releases its own mount, then its loop device" before 'umount /data/local/chroots/.ryu_linux' 'losetup -d loop1'
ok "then erases" [ "$(zeroed sda14)" = 56320 ]
ok "leaves other mounts alone" not logged 'umount /data$'

echo "== the overwrite fails"
new_root; : > "$R/zero-fails"; burn
ok "is never reported as erased" not said "Linux erased."
ok "says it was not erased" said "Linux was NOT erased: the overwrite stopped after 0 of 56320 MiB"
ok "still resets" reset_last
new_root; : > "$R/zero-hangs"; LIMIT=2 burn
ok "a hanging overwrite still resets" reset_last

echo "== a second burn after an interrupted one"
new_root; : > "$R/dev/block/sda14"; rm -r "$R/data/media" "$R/metadata/vold"; burn
ok "erases Linux again although its label is gone" [ "$rc $(zeroed sda14)" = "0 56320" ]

echo "== Linux inside super"
super() { printf '  Name: vendor_a\n  Extents:\n    0 .. 99 linear super 2048\n  Name: ryu_rootfs\n  Extents:\n    0 .. 4095 linear super 4096\n    4096 .. 5875711 linear super 9999\n  Name: default\n' > "$R/lpdump"; }
gone() { rm -r "$R/sys/class/block/sda14" "$R/dev/block/by-name/ryu_linux"; }
new_root; gone; super; dm dm-7 ryu_rootfs 5875712 254:7; dm dm-8 vendor_a 100 254:8; burn
ok "ryu_rootfs is erased" [ "$rc $(zeroed dm-7)" = "0 2869" ]
ok "nothing else in super is" untouched dm-8
new_root; gone; super; dm dm-7 ryu_rootfs 5873664 254:7; burn
ok "a size that super does not know is refused" untouched dm-7
ok "and said" said "Linux was NOT erased: ryu_rootfs is 5873664 sectors"
new_root; gone; super; sda=$R/dev/block/dm-7; burn
ok "not mapped: said, not skipped" said "super holds ryu_rootfs but Android has not mapped it"
new_root; gone; super; part sda sda20 ryu_rootfs 5875712 8:20; burn
ok "a partition of that name that is not a dm device is not written" untouched sda20
new_root; gone; burn
ok "no Linux at all is a success, and said" [ "$rc" = 0 ]
ok "no Linux at all: message" said "No Linux found."

echo "== paths"
new_root; mkdir "$R/elsewhere"; echo keep > "$R/elsewhere/f"; rm -r "$R/data/media"; ln -s "$R/elsewhere" "$R/data/media"
rm -r "$R/data/misc/vold/user_keys"; ln -s "$R/elsewhere" "$R/data/misc/vold/user_keys"; burn
ok "links are not followed" [ "$(cat "$R/elsewhere/f")" = keep ]
ok "and are reported" said "Not finished:"
new_root; rm "$R/.kaeru-burn-test-root"; burn
ok "refuses a directory that is not a test root" [ "$rc $(wc -c < "$R/log")" = "1 0" ]
new_root; mv "$R/stubs/blkdiscard" "$R/x"; burn
ok "refuses to run with a real command" [ "$rc $(wc -c < "$R/log")" = "1 0" ]
new_root; run_script "$BURN"
ok "does nothing without 'run'" [ "$rc $(wc -c < "$R/log")" = "0 0" ]

echo "== an unfinished update"
for s in 2 3 6; do
    new_root; printf "\\x08\\x0$s" > "$R/metadata/ota/state"; burn
    ok "state $s: plain wipe request" not grep -aq kaeru_burn "$R/dev/block/misc"
done
ok "and tells the person" said "choose Format data"
new_root; printf '\x28\x01' > "$R/metadata/ota/state"; burn
ok "no update: full request" grep -aq -- '--reason=kaeru_burn' "$R/dev/block/misc"

echo "== recovery"
arm() { "$R/stubs/service" call recovery 3 s16 "$1"; : > "$R/log"; }
new_root; arm "$(printf -- '--wipe_data\n--reason=kaeru_burn')"; wipe
ok "erases metadata, userdata and Linux" [ "$rc $(grep -c '^discard' "$R/log")" = "0 3" ]
ok "blanks where Android looks for a filesystem" [ "$(head -c 4096 "$R/dev/block/sda13" | tr -d '\0' | wc -c)" = 0 ]
ok "clears the request" [ "$(head -c 2048 "$R/dev/block/misc" | tr -d '\0' | wc -c)" = 0 ]
ok "keeps the slot data after it" grep -aq slotdata "$R/dev/block/misc"
ok "restarts last" [ "$(tail -n 1 "$R/log")" = "reboot " ]
idle() { [ "$rc" = 0 ] && [ ! -s "$R/log" ]; }
new_root; wipe; ok "a normal recovery start does nothing" idle
new_root; arm --wipe_data; wipe; ok "a plain wipe request is left to the recovery UI" idle
new_root; arm --reason=kaeru_burn; wipe; ok "the reason alone is not enough" idle
new_root; arm "$(printf -- '--wipe_data\n--reason=kaeru_burn2')"; wipe; ok "a similar reason is not enough" idle
burn_request=$(printf -- '--wipe_data\n--reason=kaeru_burn')
new_root; arm "$burn_request"; ln -sfn "$R/dev/block/sda14" "$R/dev/block/by-name/userdata"; wipe
ok "a wrong userdata link is refused" not logged 'discard sda13|reboot'
ok "and the request stays" grep -aq kaeru_burn "$R/dev/block/misc"
new_root; arm "$burn_request"; echo 5 > "$R/sys/devices/sda/sda14/size"; wipe
ok "an unknown Linux size is left alone, Android is still reset" [ "$(grep -c '^discard' "$R/log") $(tail -n 1 "$R/log")" = "2 reboot " ]

boots() { # running slot, boot_a, boot_b
    printf 'androidboot.slot_suffix = "%s"\n' "$1" > "$R/proc/bootconfig"
    part sde sde1 boot_a 196608 259:1; part sde sde2 boot_b 196608 259:2
    { printf 'ANDROID!\0%s' "$2"; head -c 8192 /dev/zero; } > "$R/dev/block/sde1"
    { printf 'ANDROID!\0%s' "$3"; head -c 8192 /dev/zero; } > "$R/dev/block/sde2"
}
blank() { [ "$(head -c 4096 "$R/dev/block/$1" | tr -d '\0' | wc -c)" = 0 ]; }
new_root; boots _a "" "quiet pmos_root_uuid=x"; arm "$burn_request"; wipe
ok "Linux's start-up files are blanked" blank sde2
ok "Android's are not" not blank sde1
ok "and it still restarts" [ "$(tail -n 1 "$R/log")" = "reboot " ]
new_root; boots _b "root=x" ""; arm "$burn_request"; wipe
ok "also with Linux in slot A" blank sde1
ok "and Android in slot B stays" not blank sde2
new_root; boots _b "" "quiet pmos_root_uuid=x"; arm "$burn_request"; wipe
ok "never the slot that is running" not blank sde2
new_root; boots _a "" ""; arm "$burn_request"; wipe
ok "two Androids: both stay" eval 'not blank sde1 && not blank sde2'
new_root; boots "" "" "pmos_root_uuid=x"; arm "$burn_request"; wipe
ok "unknown running slot: both stay" eval 'not blank sde1 && not blank sde2'
new_root; boots _a "" "pmos_root_uuid=x"; echo 5 > "$R/sys/devices/sda/sda14/size"; arm "$burn_request"; wipe
ok "Linux not erased: it stays startable" not blank sde2
new_root; boots _a "" "pmos_root_uuid=x"; ln -sfn "$R/dev/block/sde1" "$R/dev/block/by-name/boot_b"; arm "$burn_request"; wipe
ok "a wrong boot_b link never hits Android" not blank sde1

new_root; burn run --typo
ok "unknown flag to run is refused" [ "$rc" = 2 ]
ok "and erases nothing" not logged 'discard|service call recovery'

ok "nothing outside the test directory was ever a target" no_escape
echo "burn tests: $checks checks, $fails failed"
[ "$fails" = 0 ]
