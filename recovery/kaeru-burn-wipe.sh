#!/system/bin/sh
# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: GPL-3.0-only
# Recovery half of Burn (security-modes/kaeru-burn.sh). Runs at every recovery boot, before the
# recovery UI, and does nothing unless the bootloader message is exactly Burn's own request:
#   boot-recovery / recovery / --wipe_data / --reason=kaeru_burn
#
# AERA and OrangeFox answer a plain --wipe_data by asking for the PIN and then deleting /data
# except /data/media, so photos and downloads stayed. This discards metadata (the keys) and
# userdata as a whole and blanks their first blocks; Android then formats both on its next boot
# (they are "formattable" in the fstab) and makes new keys, as after "fastboot -w".
#
# It also discards ryu_linux, in case Burn was interrupted before it had overwritten Linux, and then
# blanks the Linux slot's boot header: otherwise recovery keeps offering a Linux that is gone and
# refuses every Android update to that slot.
#
# If anything fails, the message stays: the recovery UI starts with its own wipe request, and the
# next recovery boot tries again.

if [ "$(id -u)" = 0 ]; then
    # A test that was started as root must not reach a real device.
    [ -z "${KAERU_BURN_TEST_ROOT:-}" ] || exit 1
    ROOT=""
else
    # Host tests only: see security-modes/tests/burn-test.sh.
    ROOT=${KAERU_BURN_TEST_ROOT:-}
    [ -n "$ROOT" ] || exit 1
    [ -f "$ROOT/.kaeru-burn-test-root" ] && [ "$ROOT" != / ] && [ "$(readlink -f "$ROOT")" = "$ROOT" ] || exit 1
    for c in blkdiscard umount reboot dd; do
        [ "$(command -v "$c")" = "$ROOT/stubs/$c" ] || exit 1
    done
fi
DEV=$ROOT/dev/block
SYS=$ROOT/sys/class/block
MISC=$DEV/by-name/misc

log() {
    echo "kaeru-burn-wipe: $*"
    [ -n "$ROOT" ] || echo "kaeru-burn-wipe: $*" > /dev/kmsg 2>/dev/null
}

requested() {
    [ -e "$MISC" ] || return 1
    [ "$(dd if="$MISC" bs=32 count=1 2>/dev/null | tr -d '\000')" = boot-recovery ] || return 1
    args=$(dd if="$MISC" bs=64 skip=1 count=12 2>/dev/null | tr '\000' '\n')
    echo "$args" | grep -qxe --wipe_data && echo "$args" | grep -qxe --reason=kaeru_burn
}

# Erases the one partition whose GPT name is exactly $1, and with $2 only at one of those sizes.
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

# Prints linux, android or other. The same rule as ota-guard/kaeru-ota-guard.sh.
slot_kind() {
    header=$(dd if="$DEV/by-name/boot$1" bs=4096 count=1 2>/dev/null | tr '\000' '\n' | tr -cd '\n -~')
    if ! echo "$header" | grep -q '^ANDROID!'; then
        echo other
    elif echo "$header" | grep -Eq 'pmos_(boot|root)|(^| )root=|plymouth|systemd\.'; then
        echo linux
    else
        echo android
    fi
}

# Only when the slot that starts next holds Android and the other one Linux.
forget_linux() {
    running=$(sed -n 's/^androidboot\.slot_suffix *= *"\(_[ab]\)".*/\1/p' "$ROOT/proc/bootconfig" 2>/dev/null)
    case "$running" in
        _a) other=_b ;;
        _b) other=_a ;;
        *) log "WARNING: the running slot is unknown; Linux's start-up files stay"; return 1 ;;
    esac
    [ "$(slot_kind "$running") $(slot_kind "$other")" = "android linux" ] || return 0
    node=$(readlink -f "$DEV/by-name/boot$other")
    grep -qx "PARTNAME=boot$other" "$SYS/${node##*/}/uevent" 2>/dev/null ||
        { log "WARNING: boot$other link leads somewhere else; Linux's start-up files stay"; return 1; }
    dd if=/dev/zero of="$node" bs=4096 count=1 conv=notrunc,fsync 2>/dev/null ||
        { log "WARNING: Linux's start-up files could not be blanked"; return 1; }
    log "Linux's start-up files blanked"
}

requested || exit 0
log "Burn request found: erasing metadata and userdata"
rc=0
erase metadata || rc=1
erase userdata || rc=1
# Android's reset does not wait for Linux: 45 and 55 GiB are the only sizes it ever had.
if [ -e "$DEV/by-name/ryu_linux" ]; then
    if erase ryu_linux "94371840 115343360"; then
        forget_linux
    else
        log "WARNING: Linux was NOT erased"
    fi
fi
[ "$rc" = 0 ] || { log "not finished; leaving the request in place"; exit 1; }
# Clear the request only (the first 2 KiB); the slot data after it stays.
dd if=/dev/zero of="$MISC" bs=2048 count=1 conv=notrunc,fsync 2>/dev/null || exit 1
sync
log "done, restarting into Android"
reboot
# Do not let the recovery UI start on the blank partitions while the restart is under way.
[ -n "$ROOT" ] || sleep 30
exit 0
