#!/system/bin/sh
# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: GPL-3.0-only
# Ryū KaeruOS Burn: erase Android and the Linux system, then factory reset. There is no undo.
#
#   kaeru-burn plan            show what a burn would erase; changes nothing (the default)
#   kaeru-burn run             the real thing (kaeru-mode burn)
#   kaeru-burn run --silent    the same without notifications (duress PIN)
#
# Order, and why:
#   1. Arm    Write the wipe request into the bootloader message and read it back. From here on
#             every boot goes to recovery and wipes, even after a crash or a flat battery. If this
#             fails, stop: nothing has been erased yet. (A duress burn carries on regardless.)
#   2. Data   Vaults, compartments, containers and /data/media.
#   3. Linux  Overwrite and discard the partitions only Linux uses: ryu_linux and ryu_rootfs.
#             Linux is not encrypted, so there is no key to destroy.
#   4. Keys   Delete the keys that decrypt /data. This, not deleting files, is what protects data
#             left in flash: overwriting a file on f2fs/UFS usually writes somewhere else.
#   5. Reset  Reboot to recovery, where kaeru-burn-wipe.sh discards userdata and metadata. The
#             plain "--wipe_data" of AERA/OrangeFox keeps /data/media, so the request carries
#             REASON for that script to recognise.
#
# A duress burn destroys the keys right after step 1 instead: there the phone is in someone else's
# hands and may be switched off within seconds.
#
# Every step has a time limit, and no failure after step 1 stops the reset. Never written: super's
# own metadata, the partition table, boot images, persist, modem, FRP, or anything found by offset.
#
# Sizes are counted in 512-byte sectors and MiB: byte counts of this size overflow 32-bit shells.

REASON=kaeru_burn
NOT_ERASED="Linux was NOT erased"
RYU_LINUX_SECTORS="94371840 115343360"   # 45 GiB and 55 GiB (frogger-build/dualboot-45g)
CHUNK_MIB=1024
MIN_MIB_PER_S=64                          # slowest overwrite waited for; sets the time limit

if [ "$(id -u)" = 0 ]; then
    # Never run for real on a computer, or because a test was started as root.
    [ -z "${KAERU_BURN_TEST_ROOT:-}" ] && [ -x /system/bin/app_process64 ] ||
        { echo "kaeru-burn: refusing: this is not a running Android system" >&2; exit 1; }
    ROOT=""
    BIN=${0%/*}
    LIMIT=""
    POLL=0.2
    PATH=/system/bin:/system_ext/bin:$PATH
    export PATH
else
    # Host tests: a throwaway directory stands in for /, and every command that could change
    # something must be a stub inside it.
    ROOT=${KAERU_BURN_TEST_ROOT:-}
    BIN=$ROOT/system_ext/bin
    LIMIT=${KAERU_BURN_TEST_LIMIT:-}
    POLL=0.01
    [ -n "$ROOT" ] || { echo "kaeru-burn: needs root" >&2; exit 1; }
    [ -f "$ROOT/.kaeru-burn-test-root" ] && [ "$ROOT" != / ] && [ "$(readlink -f "$ROOT")" = "$ROOT" ] ||
        { echo "kaeru-burn: refusing: not a test root" >&2; exit 1; }
    for c in service cmd setprop getprop reboot blkdiscard umount losetup dmctl lpdump secdiscard stat dd rm find; do
        [ "$(command -v "$c")" = "$ROOT/stubs/$c" ] ||
            { echo "kaeru-burn: refusing: $c is not a test stub" >&2; exit 1; }
    done
fi
SYS=$ROOT/sys/class/block
DEV=$ROOT/dev/block
MISC=$DEV/by-name/misc
SILENT=0

log() { echo "[kaeru-burn] $*"; }
notify() {
    log "$1"
    [ "$SILENT" = 1 ] || bounded 5 cmd notification post -S bigtext -t "Burn" kaeru_burn "$1"
}

# ---------------------------------------------------------------- time limits

kill_tree() {
    for kid in $(pgrep -P "$1" 2>/dev/null); do kill_tree "$kid"; done
    kill -9 "$1" 2>/dev/null
}

# bounded SECONDS command...: its status, or 124 when it had to be killed. A process stuck in the
# kernel cannot be killed; it is left behind rather than waited for.
bounded() {
    b_limit=$1
    shift
    [ -z "$LIMIT" ] || b_limit=$LIMIT
    ("$@") >/dev/null 2>&1 &
    b_pid=$!
    b_end=$(($(date +%s) + b_limit))
    while kill -0 "$b_pid" 2>/dev/null; do
        if [ "$(date +%s)" -ge "$b_end" ]; then
            kill_tree "$b_pid"
            return 124
        fi
        sleep "$POLL"
    done
    wait "$b_pid"
}

step() {
    s_name=$1
    shift
    log "$s_name"
    bounded "$@"
    s_rc=$?
    [ "$s_rc" = 0 ] || { log "WARNING: $s_name: failed or timed out ($s_rc); carrying on"; FAILED="$FAILED $s_name;"; }
    return "$s_rc"
}

# ---------------------------------------------------------------- 1. arm

# An installed update that is waiting for its reboot, merging, or failed to merge needs /metadata
# and maybe /data: erasing them could leave Android unable to start. libsnapshot keeps the state in
# the first field of this file: 2 unverified, 3 merging, 6 merge failed. (snapshotctl is not in
# release builds.) Then only the plain request is used, and recovery decides.
update_pending() {
    case "$(od -An -tx1 -N2 "$ROOT/metadata/ota/state" 2>/dev/null | tr -d ' \n')" in
        0802 | 0803 | 0806) return 0 ;;
    esac
    return 1
}

set_message() {
    PLAIN=""
    if update_pending; then
        MESSAGE="--wipe_data"
        PLAIN="A system update was not finished, so recovery may ask you to confirm: choose Format data there. "
        log "an update is not finished: asking for the plain wipe"
    else
        MESSAGE=$(printf '%s\n%s' --wipe_data "--reason=$REASON")
    fi
}

# IRecoverySystem.setupBcb is call 3, clearBcb 4 and rebootRecoveryWithCommand 5. A wrong number after
# a platform update cannot go unnoticed: arm() reads the message back.
send_message() { service call recovery "$1" s16 "$MESSAGE"; }

arm() {
    set_message
    for try in 1 2 3; do
        bounded 20 send_message 3
        a_msg=$(dd if="$MISC" bs=32 count=1 2>/dev/null | tr -d '\000')
        a_args=$(dd if="$MISC" bs=64 skip=1 count=12 2>/dev/null | tr '\000' '\n')
        a_ok=1
        [ "$a_msg" = boot-recovery ] || a_ok=0
        for line in $MESSAGE; do
            echo "$a_args" | grep -qxe "$line" || a_ok=0
        done
        [ "$a_ok" = 1 ] && return 0
        sleep 1
    done
    return 1
}

# Takes back a request that could not be confirmed: left in place, it would erase the phone at the
# next restart. Fails unless the message is seen to be gone.
disarm() {
    bounded 20 service call recovery 4
    d_msg=$(dd if="$MISC" bs=32 count=1 2>/dev/null | tr '\000' .)
    [ -n "$d_msg" ] || return 1
    case "$d_msg" in boot-recovery*) return 1 ;; esac
}

# ---------------------------------------------------------------- 2. data, 4. keys

# Only these places are ever deleted from here, by their real path and on their own filesystem.
known_path() {
    case "$1" in
        /data/media | /metadata/vold/metadata_encryption | /data/misc/vold/user_keys | \
        /data/misc_ce/0/vold | /data/system_de/0/spblob | /data/system/locksettings.db | \
        /data/system/gatekeeper.password.key | /data/system/gatekeeper.pattern.key) ;;
        *) return 1 ;;
    esac
    [ ! -L "$ROOT$1" ] && [ "$(readlink -f "$ROOT$1")" = "$ROOT$1" ]
}

delete_media() {
    [ -e "$ROOT/data/media" ] || [ -L "$ROOT/data/media" ] || return 0
    known_path /data/media || return 3
    find "$ROOT/data/media" -xdev -mindepth 1 -depth -delete
}

KEYS="/metadata/vold/metadata_encryption /data/misc/vold/user_keys /data/misc_ce/0/vold
/data/system_de/0/spblob /data/system/locksettings.db
/data/system/gatekeeper.password.key /data/system/gatekeeper.pattern.key"

# vold's own secdiscard discards the blocks behind the file; the overwrite is only the fallback.
destroy_keys() {
    k_rc=0
    for k in $KEYS; do
        [ -e "$ROOT$k" ] || [ -L "$ROOT$k" ] || continue
        known_path "$k" || { k_rc=3; continue; }
        find "$ROOT$k" -xdev -type f 2>/dev/null | while IFS= read -r f; do
            secdiscard -- "$f"
            [ -e "$f" ] || continue
            dd if=/dev/urandom of="$f" bs=4096 count=16 conv=notrunc,fsync
            rm -f "$f"
        done
        [ -z "$(find "$ROOT$k" -xdev -type f 2>/dev/null | head -n 1)" ] || k_rc=1
    done
    sync
    return "$k_rc"
}

# ---------------------------------------------------------------- 3. Linux

# Kernel names (sda14) of every partition whose GPT name is exactly $1.
parts_named() {
    for u in "$SYS"/*/uevent; do
        grep -qx "PARTNAME=$1" "$u" 2>/dev/null && { u=${u%/uevent}; echo "${u##*/}"; }
    done
}

parent_disk() {
    d=$(readlink -f "$SYS/$1")
    d=${d%/*}
    echo "${d##*/}"
}

# Sets T_BLOCK, T_NODE, T_SECTORS, T_DEV. Returns 1 when the partition does not exist and 2 when it
# exists but is not what it must be (T_WHY says how).
find_ryu_linux() {
    T_BLOCK=$(parts_named ryu_linux)
    link=$DEV/by-name/ryu_linux
    if [ -z "$T_BLOCK" ]; then
        [ -e "$link" ] || [ -L "$link" ] || return 1
        T_WHY="the ryu_linux link does not lead to a partition of that name"; return 2
    fi
    set -- $T_BLOCK
    [ $# = 1 ] || { T_WHY="$# partitions are called ryu_linux"; return 2; }
    T_NODE=$DEV/$T_BLOCK
    [ "$(readlink -f "$link")" = "$T_NODE" ] || { T_WHY="the ryu_linux link leads somewhere else"; return 2; }
    [ -f "$SYS/$T_BLOCK/partition" ] || { T_WHY="$T_BLOCK is not a partition"; return 2; }
    set -- $(parts_named userdata)
    [ $# = 1 ] && [ "$(parent_disk "$1")" = "$(parent_disk "$T_BLOCK")" ] ||
        { T_WHY="$T_BLOCK is not on the same disk as userdata"; return 2; }
    T_SECTORS=$(cat "$SYS/$T_BLOCK/size" 2>/dev/null)
    case " $RYU_LINUX_SECTORS " in
        *" ${T_SECTORS:-none} "*) ;;
        *) T_WHY="$T_BLOCK has an unknown size (${T_SECTORS:-none} sectors)"; return 2 ;;
    esac
    T_DEV=$(cat "$SYS/$T_BLOCK/dev" 2>/dev/null)
}

find_ryu_rootfs() {
    T_BLOCK=""
    for n in "$SYS"/dm-*/dm/name; do
        [ "$(cat "$n" 2>/dev/null)" = ryu_rootfs ] || continue
        n=${n%/dm/name}
        T_BLOCK="$T_BLOCK ${n##*/}"
    done
    # The size super's own metadata gives it (sum of its extents).
    want=$(lpdump 2>/dev/null | awk '
        $1 == "Name:" { hit = ($2 == "ryu_rootfs") }
        hit && $2 == ".." { sum += $3 - $1 + 1 }
        END { printf "%d", sum }')
    set -- $T_BLOCK
    if [ $# = 0 ]; then
        [ "${want:-0}" != 0 ] || return 1
        T_WHY="super holds ryu_rootfs but Android has not mapped it"; return 2
    fi
    [ $# = 1 ] || { T_WHY="$# devices are called ryu_rootfs"; return 2; }
    T_BLOCK=$1
    T_NODE=$DEV/$T_BLOCK
    T_SECTORS=$(cat "$SYS/$T_BLOCK/size" 2>/dev/null)
    [ "${want:-0}" != 0 ] && [ "$T_SECTORS" = "$want" ] ||
        { T_WHY="ryu_rootfs is ${T_SECTORS:-none} sectors but super says ${want:-nothing}"; return 2; }
    T_DEV=$(cat "$SYS/$T_BLOCK/dev" 2>/dev/null)
}

mounts_of() { awk -v d="$1" '$3 == d { print $5 }' "$ROOT/proc/self/mountinfo" 2>/dev/null; }

loops_on() {
    for l in "$SYS"/loop*/loop/backing_file; do
        [ -f "$l" ] || continue
        back=$(cat "$l" 2>/dev/null)
        [ -n "$back" ] && [ "$(readlink -f "$ROOT$back")" = "$DEV/$1" ] || continue
        l=${l%/loop/backing_file}
        echo "${l##*/}"
    done
}

in_use() {
    [ -n "$(mounts_of "$(cat "$SYS/$1/dev")")" ] || [ -n "$(loops_on "$1")" ] ||
        [ -n "$(ls "$SYS/$1/holders" 2>/dev/null)" ]
}

# Lets go of block device $1: what is mounted from it, and the loop and dm devices on top of it.
release() {
    for m in $(mounts_of "$(cat "$SYS/$1/dev")"); do bounded 15 umount "$m"; done
    [ "${2:-0}" -lt 4 ] || return 1
    for r in $(loops_on "$1"); do
        (release "$r" $((${2:-0} + 1)))
        bounded 10 losetup -d "$DEV/$r"
    done
    for r in $(ls "$SYS/$1/holders" 2>/dev/null); do
        [ -f "$SYS/$r/dm/name" ] || continue
        (release "$r" $((${2:-0} + 1)))
        bounded 10 dmctl delete "$(cat "$SYS/$r/dm/name")"
    done
}

# Everything below goes through file descriptor 9, which was checked after it was opened.
write_zeros() { dd if=/dev/zero bs=1048576 count="$1" conv=notrunc,fsync >&9; }
discard() { blkdiscard "$@" /proc/self/fd/0 <&9; }

# Erases the device in T_*. Runs in a subshell; prints the reason when it could not.
erase_target() {
    in_use "$T_BLOCK" && release "$T_BLOCK" >/dev/null 2>&1
    in_use "$T_BLOCK" && { echo "$T_BLOCK is still in use"; return 1; }
    [ $((T_SECTORS % 2048)) = 0 ] || { echo "$T_BLOCK is not a whole number of MiB"; return 1; }
    mib=$((T_SECTORS / 2048))
    [ ! -L "$T_NODE" ] || { echo "$T_NODE is a link"; return 1; }
    exec 9<>"$T_NODE" || { echo "cannot open $T_BLOCK"; return 1; }
    # The name could have moved since it was looked up; the opened device cannot.
    [ "$(stat -L -c '%t:%T' /proc/self/fd/0 <&9)" = "$(printf '%x:%x' "${T_DEV%:*}" "${T_DEV#*:}")" ] ||
        { echo "$T_BLOCK changed while it was being opened"; return 1; }
    bounded 120 discard -s && return 0
    end=$(($(date +%s) + 60 + mib / MIN_MIB_PER_S))
    done_mib=0
    shown=$(date +%s)
    while [ "$done_mib" -lt "$mib" ]; do
        n=$((mib - done_mib))
        [ "$n" -le "$CHUNK_MIB" ] || n=$CHUNK_MIB
        left=$((end - $(date +%s)))
        [ "$left" -gt 0 ] && bounded "$left" write_zeros "$n" ||
            { echo "the overwrite stopped after $done_mib of $mib MiB"; bounded 120 discard; return 1; }
        done_mib=$((done_mib + n))
        if [ $(($(date +%s) - shown)) -ge 5 ]; then
            shown=$(date +%s)
            notify "Erasing Linux: $((done_mib * 100 / mib))%" >&2
        fi
    done
    bounded 120 discard || log "WARNING: overwritten, but $T_BLOCK does not accept a discard" >&2
    return 0
}

# LINUX: erased, none, or failed. Never "erased" unless every Linux partition found was erased.
erase_linux() {
    LINUX=none
    [ "$(getprop init.svc.zygote)" = running ] || { LINUX=failed; notify "$NOT_ERASED: Android is not the running system"; return 1; }
    for t in ryu_linux ryu_rootfs; do
        T_WHY=""
        "find_$t"
        case $? in
            0) ;;
            1) continue ;;
            *) LINUX=failed; notify "$NOT_ERASED: $T_WHY"; continue ;;
        esac
        label=$(dd if="$T_NODE" bs=1024 skip=$((124928 * 4 + 1)) count=1 2>/dev/null | dd bs=1 skip=120 count=16 2>/dev/null | tr -cd 'A-Za-z0-9_')
        notify "Erasing Linux: $t, $((T_SECTORS / 2097152)) GiB (filesystem: ${label:-not found})"
        if why=$(erase_target); then
            [ "$LINUX" = failed ] || LINUX=erased
            log "$t erased"
        else
            LINUX=failed
            notify "$NOT_ERASED: $why"
        fi
    done
    [ "$LINUX" != none ] || log "there is no Linux partition to erase"
    [ "$LINUX" != failed ]
}

# ---------------------------------------------------------------- 5. reset

reset_phone() {
    # Deletes every Keystore and Secretkeeper key as well, then reboots to recovery.
    bounded 25 send_message 5
    sleep "${KAERU_BURN_TEST_WAIT:-15}"
    bounded 10 setprop sys.powerctl reboot,recovery
    sleep "${KAERU_BURN_TEST_WAIT:-15}"
    reboot recovery
}

run() {
    trap '' HUP INT TERM
    FAILED=""
    if ! arm; then
        if [ "$SILENT" = 0 ]; then
            if disarm; then
                notify "Burn stopped: the factory reset could not be requested. Nothing was erased."
            else
                notify "Burn stopped before deleting anything, but its request could not be withdrawn: the phone may still erase itself at the next restart. Save what you need first."
            fi
            exit 1
        fi
        log "the factory reset could not be requested"
    fi
    # The phone must not fall asleep in the middle of the overwrite.
    echo kaeru_burn > "$ROOT/sys/power/wake_lock" 2>/dev/null
    notify "Burn started. Keep the phone on."
    [ "$SILENT" = 0 ] || step "destroy storage keys" 45 destroy_keys
    step "lock vaults and destroy their headers" 90 "$BIN/kaeru-vault" shred-all
    step "remove compartments" 60 "$BIN/kaeru-compartment" wipe-all
    step "remove containers" 90 "$BIN/kaeru-mode" burn-containers
    step "delete files in internal storage" 120 delete_media
    erase_linux
    [ "$SILENT" = 1 ] || step "destroy storage keys" 45 destroy_keys
    case "$LINUX" in
        erased) l_text="Linux erased." ;;
        none) l_text="No Linux found." ;;
        *) l_text="$NOT_ERASED." ;;
    esac
    notify "$l_text ${FAILED:+Not finished:$FAILED }${PLAIN}Restarting to finish the factory reset."
    # Long enough to read, since the reset removes the message.
    [ "$LINUX$PLAIN" = erased ] || [ "$LINUX$PLAIN" = none ] || [ "$SILENT" = 1 ] || sleep "${KAERU_BURN_TEST_WAIT:-10}"
    reset_phone
    [ "$LINUX" != failed ] && [ -z "$FAILED" ]
}

plan() {
    echo "Nothing is changed by this command. A burn would:"
    if update_pending; then echo "  1. ask recovery for a plain wipe, because an update is not finished"
    else echo "  1. ask recovery to discard userdata and metadata"; fi
    echo "  2. destroy vault headers, compartments, containers and /data/media"
    l_any=0
    for t in ryu_linux ryu_rootfs; do
        T_WHY=""
        "find_$t"
        case $? in
            0) l_any=1; mib=$((T_SECTORS / 2048))
               echo "  3. overwrite Linux on $t ($T_BLOCK, $((mib / 1024)) GiB), for at most $(((60 + mib / MIN_MIB_PER_S) / 60)) minutes" ;;
            2) l_any=1; echo "  3. NOT erase Linux on $t: $T_WHY" ;;
        esac
    done
    [ "$l_any" = 1 ] || echo "  3. find no Linux to erase"
    echo "  4. destroy the keys that decrypt /data"
    echo "  5. restart into recovery to finish the factory reset"
}

case "${1:-plan}" in
    plan) plan ;;
    run)
        case "$#" in
            1) ;;
            2) [ "$2" = --silent ] || { echo "usage: kaeru-burn <plan|run [--silent]>" >&2; exit 2; }
               SILENT=1 ;;
            *) echo "usage: kaeru-burn <plan|run [--silent]>" >&2; exit 2 ;;
        esac
        run
        ;;
    *) echo "usage: kaeru-burn <plan|run [--silent]>" >&2; exit 2 ;;
esac
