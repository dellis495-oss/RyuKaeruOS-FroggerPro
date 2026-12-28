#!/system/bin/sh
# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: GPL-3.0-only
# Shared LUKS2 encrypted volume manager for Slot A (Android) <-> Slot B (Linux).
#
# Manages nested GPT partition p3 ("ryu_shared", 25.00 GiB) inside /dev/block/by-name/ryu_linux
# (sda14, 55 GiB). Both Android chroots (ba-common.sh / RyuHeart) and Linux ryu-box
# (podman --rootfs) mount the exact same live ext4 .img rootfses, wordlists, and loot from it.
#
# Uses literal decimal strings for byte sizes so Android's 32-bit mksh arithmetic never overflows.
# Always inspects p3 via a loop device starting at offset 0 so od/dd never need >32-bit offsets.
#
# Usage (as root):
#   ryu-shared.sh status
#   ryu-shared.sh [--stdin] init [--force-wipe]
#   ryu-shared.sh [--stdin] unlock
#   ryu-shared.sh lock [--force]
#   ryu-shared.sh migrate <blackarch|kali|parrot|alpine> [--keep-local]

PATH="/system_ext/bin:/system/bin:/vendor/bin:${PATH:-/system/bin}"
export PATH

SELF=$(readlink -f "$0")
. "${SELF%/*}/ba-common.sh"
ba_require_root
ba_global_ns "$SELF" "$@"

# Nested GPT geometry for 55 GiB sda14 (frogger-build/ryu_linux_layout.py).
# Decimal literals only (Android mksh integer arithmetic is 32-bit signed).
RYU_SHARED_DISK_BYTES="59055800320"
RYU_SHARED_OFFSET="32212254720"   # LBA 7864320 * 4096 (exact 30 GiB)
RYU_SHARED_BYTES="26843525120"    # 6553595 * 4096 (~25.00 GiB)
RYU_SHARED_GPT_MAGIC="4546492050415254"
RYU_SHARED_GUID_LE="ad4e0edbcce2475a92b517df8c645eb2"
RYU_SHARED_FIRST_LBA_LE="0000780000000000"
RYU_SHARED_LAST_LBA_LE="faffdb0000000000"

DEV="${RYU_LINUX_DEV:-/dev/block/by-name/ryu_linux}"
MNT="${RYU_SHARED_MNT:-/data/local/ryu-shared}"
MAPPER="${RYU_SHARED_MAPPER:-ryu-shared}"
CS="${RYU_CRYPTSETUP:-cryptsetup}"
ALL_CHROOTS="blackarch kali parrot alpine"

PASS_STDIN=0
SHARED_PASS=""

log() { echo "[ryu-shared] $*"; }
die() { echo "[ryu-shared] ERROR: $*" >&2; exit 1; }

read_hex() {
    od -An -tx1 -j "$2" -N "$3" "$1" 2>/dev/null | tr -d '[:space:]'
}

check_no_symlinks() {
    _parent=$(dirname "$MNT")
    for _p in "$BA_DIR" "$_parent" "$MNT"; do
        [ ! -L "$_p" ] || die "refusing symlink at $_p"
    done
}

mapper_path() {
    if [ -e "/dev/mapper/$MAPPER" ]; then
        echo "/dev/mapper/$MAPPER"
    elif [ -e "/dev/block/mapper/$MAPPER" ]; then
        echo "/dev/block/mapper/$MAPPER"
    else
        echo ""
    fi
}

run_cryptsetup() {
    command -v "$CS" >/dev/null 2>&1 || [ -x "$CS" ] \
        || die "cryptsetup not found ($CS); shared vault requires /system_ext/bin/cryptsetup"
    if [ -d /run/cryptsetup ]; then
        "$CS" "$@"
    else
        "$CS" --disable-locks "$@"
    fi
}

run_cryptsetup_key() {
    if [ "$PASS_STDIN" = 1 ]; then
        printf '%s' "$SHARED_PASS" | run_cryptsetup --key-file=- "$@"
    else
        run_cryptsetup "$@"
    fi
}

# Verify DEV is a 55 GiB ryu_linux partition with nested GPT p3 = ryu_shared at exact LBAs.
# Sets VERIFY_REASON on failure; never touches p1 or p2.
VERIFY_REASON=""
verify_p3() {
    VERIFY_REASON=""
    if [ ! -b "$DEV" ]; then
        VERIFY_REASON="no ryu_linux block device at $DEV"
        return 1
    fi
    _sz=$(blockdev --getsize64 "$DEV" 2>/dev/null || echo "")
    if [ "$_sz" != "$RYU_SHARED_DISK_BYTES" ]; then
        VERIFY_REASON="$DEV size is ${_sz:-unknown} bytes (expected $RYU_SHARED_DISK_BYTES)"
        return 1
    fi
    _gpt=$(read_hex "$DEV" 4096 8)
    if [ "$_gpt" != "$RYU_SHARED_GPT_MAGIC" ]; then
        VERIFY_REASON="$DEV has no primary GPT header"
        return 1
    fi
    _guid=$(read_hex "$DEV" 8464 16)
    if [ "$_guid" != "$RYU_SHARED_GUID_LE" ]; then
        VERIFY_REASON="$DEV does not have p3 ryu_shared (PARTUUID mismatch; reflash with updated layout)"
        return 1
    fi
    _first=$(read_hex "$DEV" 8480 8)
    _last=$(read_hex "$DEV" 8488 8)
    if [ "$_first" != "$RYU_SHARED_FIRST_LBA_LE" ] || [ "$_last" != "$RYU_SHARED_LAST_LBA_LE" ]; then
        VERIFY_REASON="$DEV p3 LBA bounds mismatch (got $_first..$_last)"
        return 1
    fi
    return 0
}

find_p3_loop() {
    _real=$(readlink -f "$DEV" 2>/dev/null || echo "$DEV")
    for _dir in /sys/block/loop*; do
        [ -r "$_dir/loop/backing_file" ] && [ -r "$_dir/loop/offset" ] || continue
        _bf=$(cat "$_dir/loop/backing_file" 2>/dev/null || echo "")
        _off=$(cat "$_dir/loop/offset" 2>/dev/null || echo "")
        if { [ "$_bf" = "$_real" ] || [ "$_bf" = "$DEV" ]; } && [ "$_off" = "$RYU_SHARED_OFFSET" ]; then
            _name=${_dir#/sys/block/}
            for _node in "/dev/block/$_name" "/dev/$_name"; do
                if [ -b "$_node" ]; then
                    echo "$_node"
                    return 0
                fi
            done
        fi
    done
    return 1
}

detach_p3_loops() {
    _real=$(readlink -f "$DEV" 2>/dev/null || echo "$DEV")
    for _dir in /sys/block/loop*; do
        [ -r "$_dir/loop/backing_file" ] && [ -r "$_dir/loop/offset" ] || continue
        _bf=$(cat "$_dir/loop/backing_file" 2>/dev/null || echo "")
        _off=$(cat "$_dir/loop/offset" 2>/dev/null || echo "")
        if { [ "$_bf" = "$_real" ] || [ "$_bf" = "$DEV" ]; } && [ "$_off" = "$RYU_SHARED_OFFSET" ]; then
            _name=${_dir#/sys/block/}
            for _node in "/dev/block/$_name" "/dev/$_name"; do
                [ -b "$_node" ] && losetup -d "$_node" 2>/dev/null && break
            done
        fi
    done
}

# Attach a loop covering only p3. $1 = "ro" or "rw".
attach_p3_loop() {
    _mode="$1"
    if [ "$_mode" = ro ]; then
        losetup -r -s -f -o "$RYU_SHARED_OFFSET" -S "$RYU_SHARED_BYTES" "$DEV"
    else
        _existing=$(find_p3_loop 2>/dev/null || true)
        if [ -n "$_existing" ]; then
            echo "$_existing"
            return 0
        fi
        losetup -s -f -o "$RYU_SHARED_OFFSET" -S "$RYU_SHARED_BYTES" "$DEV"
    fi
}

# Classify p3 header from a loop device starting at offset 0.
# Echoes: luks | ext4 | empty | error
probe_p3_header() {
    _l="$1"
    for _at in 0 16384; do
        _magic=$(read_hex "$_l" "$_at" 6)
        [ "${#_magic}" = 12 ] || { echo error; return 1; }
        case "$_magic" in
            4c554b53babe|534b554cbabe) echo luks; return 0 ;;
        esac
    done
    _ext=$(read_hex "$_l" 1080 2)
    [ "${#_ext}" = 4 ] || { echo error; return 1; }
    if [ "$_ext" = 53ef ]; then
        echo ext4
        return 0
    fi
    echo empty
    return 0
}

ensure_dirs() {
    chmod 0700 "$MNT" 2>/dev/null || true
    for _d in chroots wordlists loot exports; do
        mkdir -p "$MNT/$_d" || die "cannot create $MNT/$_d"
        [ ! -L "$MNT/$_d" ] || die "refusing symlink at $MNT/$_d"
    done
    # Files sent between the systems. Linux reads them as its first user (1000).
    [ ! -L "$MNT/inbox" ] || die "refusing symlink at $MNT/inbox"
    for _d in inbox/linux inbox/android; do
        mkdir -p "$MNT/$_d" || die "cannot create $MNT/$_d"
        [ ! -L "$MNT/$_d" ] || die "refusing symlink at $MNT/$_d"
        chown 1000:1000 "$MNT/$_d" 2>/dev/null || true
        chmod 0700 "$MNT/$_d" 2>/dev/null || true
    done
}

detach_loops_under_mnt() {
    for _f in /sys/block/loop*/loop/backing_file; do
        [ -r "$_f" ] || continue
        _bf=$(cat "$_f" 2>/dev/null || echo "")
        case "$_bf" in
            "$MNT/"*)
                _name=${_f#/sys/block/}; _name=${_name%%/*}
                for _node in "/dev/block/$_name" "/dev/$_name"; do
                    [ -b "$_node" ] && losetup -d "$_node" 2>/dev/null && break
                done
                ;;
        esac
    done
}

cmd_status() {
    echo "mount=$MNT"
    echo "device=$DEV"
    echo "size_bytes=$RYU_SHARED_BYTES"
    if [ -L "$MNT" ]; then
        echo "state=absent"
        echo "reason=symlink at $MNT"
        return 0
    fi
    if ba_is_mounted "$MNT"; then
        echo "state=unlocked"
        set -- $(df -k "$MNT" 2>/dev/null | tail -1)
        echo "used_kib=${3:-0}"
        echo "free_kib=${4:-0}"
        _found=""
        for _c in $ALL_CHROOTS; do
            if [ -f "$MNT/chroots/$_c.img" ] && [ ! -L "$MNT/chroots/$_c.img" ]; then
                if [ -z "$_found" ]; then _found="$_c"; else _found="$_found,$_c"; fi
            fi
        done
        echo "chroots=$_found"
        return 0
    fi
    if ! verify_p3; then
        echo "state=absent"
        echo "reason=$VERIFY_REASON"
        return 0
    fi
    _created=0
    _loop=$(find_p3_loop 2>/dev/null || true)
    if [ -z "$_loop" ]; then
        _loop=$(attach_p3_loop ro 2>/dev/null || true)
        [ -n "$_loop" ] || { echo "state=absent"; echo "reason=losetup failed"; return 0; }
        _created=1
    fi
    _hdr=$(probe_p3_header "$_loop" 2>/dev/null || echo error)
    [ "$_created" = 1 ] && losetup -d "$_loop" 2>/dev/null || true
    case "$_hdr" in
        luks) echo "state=locked" ;;
        empty|ext4) echo "state=uninitialized" ;;
        *) echo "state=absent"; echo "reason=unable to read p3 header" ;;
    esac
}

cmd_init() {
    check_no_symlinks
    FORCE_WIPE=0
    [ "${1:-}" = "--force-wipe" ] && FORCE_WIPE=1
    if [ "$PASS_STDIN" = 1 ] && [ "${#SHARED_PASS}" -lt 12 ]; then
        die "use a passphrase of at least 12 characters"
    fi
    ba_is_mounted "$MNT" && die "shared volume is already mounted at $MNT"
    [ -z "$(mapper_path)" ] || die "mapper $MAPPER is already open; lock it first"
    verify_p3 || die "$VERIFY_REASON"

    _loop=$(attach_p3_loop rw) || die "cannot attach loop for p3"
    _created_loop=1
    _cleanup_init() {
        _dm=$(mapper_path)
        [ -n "$_dm" ] && run_cryptsetup close "$MAPPER" 2>/dev/null || true
        [ "$_created_loop" = 1 ] && losetup -d "$_loop" 2>/dev/null || true
    }
    trap _cleanup_init EXIT
    trap 'exit 1' INT TERM

    _hdr=$(probe_p3_header "$_loop" 2>/dev/null || echo error)
    [ "$_hdr" != error ] || die "cannot read p3 header"
    if [ "$_hdr" != empty ] && [ "$FORCE_WIPE" != 1 ]; then
        die "p3 already contains $_hdr data (pass --force-wipe to reinitialize)"
    fi

    _batch=""
    [ "$PASS_STDIN" = 1 ] && _batch="--batch-mode"
    log "Formatting p3 (ryu_shared) with LUKS2 (aes-xts-plain64, 512-bit, 4K sector, argon2id)..."
    if ! run_cryptsetup_key luksFormat $_batch \
            --type luks2 --cipher aes-xts-plain64 --key-size 512 --hash sha256 \
            --sector-size 4096 --pbkdf argon2id --pbkdf-memory 262144 --pbkdf-parallel 4 "$_loop"; then
        log "WARN: argon2id luksFormat failed; retrying with pbkdf2."
        run_cryptsetup_key luksFormat $_batch \
            --type luks2 --cipher aes-xts-plain64 --key-size 512 --hash sha256 \
            --sector-size 4096 --pbkdf pbkdf2 "$_loop" || die "luksFormat failed"
    fi

    run_cryptsetup_key open "$_loop" "$MAPPER" || die "cryptsetup open failed"
    _dm=$(mapper_path)
    [ -n "$_dm" ] || die "mapper device did not appear for $MAPPER"
    mke2fs -t ext4 -L ryu_shared "$_dm" || die "mke2fs failed on $_dm"
    mkdir -p "$MNT" || die "cannot create $MNT"
    chmod 0700 "$MNT"
    mount -t ext4 -o noatime,nodev,nosuid "$_dm" "$MNT" || die "mount failed on $_dm"
    ensure_dirs
    sync
    trap - EXIT INT TERM
    log "Shared vault initialized and mounted at $MNT"
}

cmd_unlock() {
    check_no_symlinks
    if ba_is_mounted "$MNT"; then
        ensure_dirs
        log "Already unlocked at $MNT"
        return 0
    fi
    verify_p3 || die "$VERIFY_REASON"
    _loop=$(find_p3_loop 2>/dev/null || true)
    _created_loop=0
    if [ -z "$_loop" ]; then
        _loop=$(attach_p3_loop rw) || die "cannot attach loop for p3"
        _created_loop=1
    fi
    _opened_here=0
    _cleanup_unlock() {
        [ "$_opened_here" = 1 ] && run_cryptsetup close "$MAPPER" 2>/dev/null || true
        [ "$_created_loop" = 1 ] && losetup -d "$_loop" 2>/dev/null || true
    }
    trap _cleanup_unlock EXIT
    trap 'exit 1' INT TERM

    _dm=$(mapper_path)
    if [ -z "$_dm" ]; then
        _hdr=$(probe_p3_header "$_loop" 2>/dev/null || echo error)
        [ "$_hdr" = luks ] || die "p3 is not a LUKS2 volume (state: $_hdr); run init first"
        run_cryptsetup_key open "$_loop" "$MAPPER" || die "unlock failed (wrong passphrase or corrupt header)"
        _opened_here=1
        _dm=$(mapper_path)
        [ -n "$_dm" ] || die "mapper device did not appear for $MAPPER"
    fi

    mkdir -p "$MNT" || die "cannot create $MNT"
    chmod 0700 "$MNT"
    mount -t ext4 -o noatime,nodev,nosuid "$_dm" "$MNT" || die "mount failed on $_dm"
    ensure_dirs
    trap - EXIT INT TERM
    log "Unlocked and mounted at $MNT"
}

cmd_lock() {
    _force=""
    [ "${1:-}" = "--force" ] && _force="--force"
    if [ -d "$MNT/chroots" ]; then
        for _c in $ALL_CHROOTS; do
            if [ -f "$MNT/chroots/$_c.img" ]; then
                _cmnt="$BA_DIR/$_c"
                [ "$_c" = kali ] && _cmnt="/data/local/nhsystem/kali-arm64"
                if ba_is_mounted "$_cmnt"; then
                    log "Unmounting shared chroot $_c..."
                    if [ -n "$_force" ]; then
                        CHROOT="$_c" BA_IMG="$MNT/chroots/$_c.img" BA_KEEP_IMAGE=0 sh "${SELF%/*}/ba-umount.sh" --force \
                            || die "failed to unmount shared chroot $_c"
                    else
                        CHROOT="$_c" BA_IMG="$MNT/chroots/$_c.img" BA_KEEP_IMAGE=0 sh "${SELF%/*}/ba-umount.sh" \
                            || die "shared chroot $_c is still busy (stop it or pass --force)"
                    fi
                fi
            fi
        done
    fi
    detach_loops_under_mnt
    if ba_is_mounted "$MNT"; then
        sync
        umount "$MNT" 2>/dev/null || umount -l "$MNT" 2>/dev/null || die "could not unmount $MNT"
    fi
    if [ -n "$(mapper_path)" ]; then
        run_cryptsetup close "$MAPPER" 2>/dev/null || dmctl delete "$MAPPER" 2>/dev/null || die "could not close $MAPPER"
    fi
    detach_p3_loops
    log "Locked."
}

cmd_migrate() {
    _name="${1:-}"
    _keep=0
    [ "${2:-}" = "--keep-local" ] && _keep=1
    case "$_name" in
        blackarch|kali|parrot|alpine) ;;
        *) die "usage: $0 migrate <blackarch|kali|parrot|alpine> [--keep-local]" ;;
    esac
    check_no_symlinks
    ba_is_mounted "$MNT" || die "shared vault is locked; unlock it first"
    ensure_dirs
    _src="$BA_DIR/$_name.img"
    _dst="$MNT/chroots/$_name.img"
    [ -f "$_src" ] && [ ! -L "$_src" ] || die "local image not found: $_src"
    [ ! -e "$_dst" ] && [ ! -L "$_dst" ] || die "shared image already exists: $_dst"

    _cmnt="$BA_DIR/$_name"
    [ "$_name" = kali ] && _cmnt="/data/local/nhsystem/kali-arm64"
    if ba_is_mounted "$_cmnt"; then
        log "Unmounting $_name before migrating..."
        CHROOT="$_name" BA_IMG="$_src" BA_KEEP_IMAGE=0 sh "${SELF%/*}/ba-umount.sh" \
            || die "cannot unmount $_name (stop running sessions first)"
    fi

    _need_k=$(du -k "$_src" | awk '{print $1}')
    set -- $(df -k "$MNT" | tail -1)
    _free_k="${4:-0}"
    _req_k=$((_need_k + 131072))
    if [ "$_free_k" -lt "$_req_k" ]; then
        die "not enough space in shared vault (${_free_k} KiB free, need ${_req_k} KiB)"
    fi

    _tmp="$_dst.partial"
    rm -f "$_tmp"
    log "Copying $_src -> $_dst (${_need_k} KiB used)..."
    if ! cp --sparse=always "$_src" "$_tmp" 2>/dev/null; then
        cp "$_src" "$_tmp" || { rm -f "$_tmp"; die "copy failed"; }
    fi
    if command -v e2fsck >/dev/null 2>&1; then
        e2fsck -fn "$_tmp" >/dev/null 2>&1 || { rm -f "$_tmp"; die "e2fsck failed on copied image"; }
    fi
    mv "$_tmp" "$_dst" || { rm -f "$_tmp"; die "rename failed"; }
    BA_IMG="$_dst" ba_label_image
    sync
    if [ "$_keep" = 0 ]; then
        rm -f "$_src" || log "WARNING: migrated image is ready, but could not remove $_src"
    fi
    log "Migrated $_name to $_dst"
}

# --- "Send to the other system" ---------------------------------------------------------------
# Nothing is written unless the vault is mounted, so a sent file is never on the phone unencrypted.

inbox_ready() {
    check_no_symlinks
    ba_is_mounted "$MNT" || die "shared vault is locked; unlock it first"
    ensure_dirs
}

inbox_name() {
    case "$1" in
        ""|.*|*/*|*"
"*) die "that file name can't be used" ;;
    esac
}

inbox_token() {
    case "$1" in ""|*[!0-9a-f]*) die "bad transfer id" ;; esac
}

# A file for Linux arrives in two steps, so a copy that was cut off never looks like a whole file:
#   put ID            standard input goes to a hidden file
#   commit ID BYTES NAME   it gets its name, if it has the right size. Never replaces a file.
cmd_put() {
    inbox_token "${1:-}"
    inbox_ready
    rm -f "$MNT/inbox/linux"/.sending-*
    cat > "$MNT/inbox/linux/.sending-$1" || die "copy failed (is the vault full?)"
}

cmd_commit() {
    inbox_token "${1:-}"
    case "${2:-}" in ""|*[!0-9]*) die "bad size" ;; esac
    inbox_name "${3:-}"
    inbox_ready
    _dir="$MNT/inbox/linux"
    _tmp="$_dir/.sending-$1"
    [ -f "$_tmp" ] && [ ! -L "$_tmp" ] || die "the file did not arrive"
    if [ "$(stat -c %s "$_tmp")" != "$2" ]; then
        rm -f "$_tmp"
        die "the file did not arrive complete (is the vault full?)"
    fi
    chown 1000:1000 "$_tmp" && chmod 0600 "$_tmp" || { rm -f "$_tmp"; die "cannot hand the file to Linux"; }
    case "$3" in
        ?*.*) _base=${3%.*}; _ext=.${3##*.} ;;
        *) _base=$3; _ext="" ;;
    esac
    _to="$3"
    _n=1
    while [ -e "$_dir/$_to" ] || [ -L "$_dir/$_to" ]; do
        _to="$_base ($_n)$_ext"
        _n=$((_n + 1))
    done
    mv "$_tmp" "$_dir/$_to" || { rm -f "$_tmp"; die "rename failed"; }
    sync
    echo "sent=$_to"
}

# inbox: one "SIZE NAME" line for each file Linux sent.
cmd_inbox() {
    inbox_ready
    for _f in "$MNT/inbox/android"/*; do
        [ -f "$_f" ] && [ ! -L "$_f" ] || continue
        case "${_f##*/}" in *"
"*) continue ;; esac
        echo "$(stat -c %s "$_f") ${_f##*/}"
    done
}

inbox_file() {
    inbox_name "${1:-}"
    inbox_ready
    _f="$MNT/inbox/android/$1"
    [ -f "$_f" ] && [ ! -L "$_f" ] || die "that file is no longer there"
}

if [ "${1:-}" = "--stdin" ]; then
    PASS_STDIN=1
    shift
fi
CMD="${1:-status}"
[ $# -gt 0 ] && shift

if [ "$PASS_STDIN" = 1 ]; then
    IFS= read -r SHARED_PASS || true
    [ -n "$SHARED_PASS" ] || die "--stdin given but no passphrase on stdin"
fi

case "$CMD" in
    status)  cmd_status ;;
    init)    cmd_init "$@" ;;
    unlock)  cmd_unlock "$@" ;;
    lock)    cmd_lock "$@" ;;
    migrate) cmd_migrate "$@" ;;
    put)     cmd_put "$@" ;;
    commit)  cmd_commit "$@" ;;
    inbox)   cmd_inbox ;;
    fetch)   inbox_file "$@"; cat "$_f" ;;
    drop)    inbox_file "$@"; rm -f "$_f" || die "cannot remove it" ;;
    *) die "usage: $0 [--stdin] <status|init [--force-wipe]|unlock|lock [--force]|migrate <name> [--keep-local]|put <id>|commit <id> <bytes> <name>|inbox|fetch <name>|drop <name>>" ;;
esac
