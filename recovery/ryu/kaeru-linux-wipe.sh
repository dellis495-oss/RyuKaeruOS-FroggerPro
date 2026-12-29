#!/system/bin/sh
# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: GPL-3.0-only
# Ryu Recovery: erase Linux on a dual-boot phone and leave Android startable.
#
#   kaeru-linux-wipe.sh          erase
#   kaeru-linux-wipe.sh --check  make every check, change nothing
#
# Exit 0: done. 2: refused, nothing changed on Linux or Android. 1: failed partway.
# The last line of output is a sentence for the screen.
#
# Order matters. Android's slot is made active and read back first, so an interrupted wipe never
# leaves the phone trying to start a Linux that is gone. The Linux slot's boot header is blanked
# last: without it, kaeru-ota-guard and recovery see an empty slot and allow updates again.

if [ "$(id -u)" = 0 ]; then
    [ -z "${KAERU_BURN_TEST_ROOT:-}" ] || exit 1
    ROOT=""
else
    # Host tests only: see tests/linux-wipe-test.sh.
    ROOT=${KAERU_BURN_TEST_ROOT:-}
    [ -n "$ROOT" ] || exit 1
    [ -f "$ROOT/.kaeru-burn-test-root" ] && [ "$ROOT" != / ] && [ "$(readlink -f "$ROOT")" = "$ROOT" ] || exit 1
    for c in blkdiscard umount dd ryu-slot; do
        [ "$(command -v "$c")" = "$ROOT/stubs/$c" ] || exit 1
    done
fi
DEV=$ROOT/dev/block
SYS=$ROOT/sys/class/block
SIZES="94371840 115343360"   # 45 and 55 GiB, the only sizes ryu_linux ever had
discarded=1

log() {
    case "$*" in *"does not accept a discard"*) discarded=0 ;; esac
    echo "kaeru-linux-wipe: $*"
    [ -n "$ROOT" ] || echo "kaeru-linux-wipe: $*" > /dev/kmsg 2>/dev/null
}
refuse() { log "$1"; echo "Nothing was erased: $1."; exit 2; }

# Erases the one partition whose GPT name is exactly $1, and with $2 only at one of those sizes.
# The same function as in kaeru-burn-wipe.sh; the tests compare them.
erase() {
    block=""
    for u in "$SYS"/*/uevent; do
        grep -qx "PARTNAME=$1" "$u" 2>/dev/null || continue
        [ -z "$block" ] || { log "more than one $1 partition"; return 1; }
        block=${u%/uevent}
        block=${block##*/}
    done
    [ -n "$block" ] && [ -f "$SYS/$block/partition" ] || { log "no $1 partition"; return 1; }
    node=$DEV/$block
    [ "$(readlink -f "$DEV/by-name/$1")" = "$node" ] || { log "$1 link leads somewhere else"; return 1; }
    size=$(cat "$SYS/$block/size")
    case " ${2:-$size} " in
        *" $size "*) ;;
        *) log "$1 has an unknown size"; return 1 ;;
    esac
    dev=$(cat "$SYS/$block/dev")
    for m in $(awk -v d="$dev" '$3 == d { print $5 }' "$ROOT/proc/self/mountinfo" 2>/dev/null); do
        umount "$m" || { log "$1 is in use"; return 1; }
    done
    mib=$((size / 2048))
    [ "$mib" -gt 0 ] || return 1
    [ "$mib" -le 16 ] || mib=16
    blkdiscard "$node" || log "WARNING: $1 does not accept a discard; its old blocks are only unreferenced"
    # The part a filesystem or key is recognised by, so that Android formats it again.
    dd if=/dev/zero of="$node" bs=1048576 count="$mib" conv=notrunc,fsync 2>/dev/null ||
        { log "could not blank $1"; return 1; }
    log "$1 erased"
}

# Prints the block name of the one partition called $1 whose by-name link is right.
find_part() {
    found=""
    for u in "$SYS"/*/uevent; do
        grep -qx "PARTNAME=$1" "$u" 2>/dev/null || continue
        [ -z "$found" ] || return 1
        found=${u%/uevent}
        found=${found##*/}
    done
    [ -n "$found" ] && [ -f "$SYS/$found/partition" ] || return 1
    [ "$(readlink -f "$DEV/by-name/$1")" = "$DEV/$found" ] || return 1
    echo "$found"
}

# Prints linux, android or other. The same rule as ota-guard/kaeru-ota-guard.sh.
slot_kind() {
    header=$(dd if="$DEV/$1" bs=4096 count=1 2>/dev/null | tr '\000' '\n' | tr -cd '\n -~')
    if ! echo "$header" | grep -q '^ANDROID!'; then
        echo other
    elif echo "$header" | grep -Eq 'pmos_(boot|root)|(^| )root=|plymouth|systemd\.'; then
        echo linux
    else
        echo android
    fi
}

boot_a=$(find_part boot_a) || refuse "slot A could not be identified"
boot_b=$(find_part boot_b) || refuse "slot B could not be identified"
case "$(slot_kind "$boot_a") $(slot_kind "$boot_b")" in
    "android linux") android=0 linux_boot=boot_b ;;
    "linux android") android=1 linux_boot=boot_a ;;
    *) refuse "one slot must hold Android and the other Linux" ;;
esac
linux=$(find_part ryu_linux) || refuse "the Linux partition could not be identified"
case " $SIZES " in
    *" $(cat "$SYS/$linux/size") "*) ;;
    *) refuse "the Linux partition has an unknown size" ;;
esac
active=$(ryu-slot get-active) || refuse "the active slot could not be read"
[ "${1:-}" != --check ] || { echo "Ready to erase Linux."; exit 0; }

if [ "$active" != "$android" ]; then
    ryu-slot set-active "$android" || refuse "Android's slot could not be made active"
    [ "$(ryu-slot get-active)" = "$android" ] || refuse "Android's slot did not become active"
fi

erase ryu_linux "$SIZES" || { echo "Linux may be only partly erased. Try again."; exit 1; }
dd if=/dev/zero of="$DEV/$(find_part "$linux_boot")" bs=4096 count=1 conv=notrunc,fsync 2>/dev/null ||
    { echo "Linux's files are gone, but its start-up files are not. Try again."; exit 1; }
sync
if [ "$discarded" = 1 ]; then
    echo "Linux was erased."
else
    echo "Linux was removed, but its old data may still be readable with special tools."
fi
