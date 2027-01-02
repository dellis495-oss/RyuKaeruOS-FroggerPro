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
# Reaches p3 through a device-mapper linear map that starts at offset 0. Not a loop device: the
# loop driver reads as u:r:kernel:s0, and SELinux gives the kernel no access to block_device.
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
RYU_SHARED_START_SECTOR="62914560"  # RYU_SHARED_OFFSET / 512
RYU_SHARED_SECTORS="52428760"       # RYU_SHARED_BYTES / 512
RYU_SHARED_GPT_MAGIC="4546492050415254"
RYU_SHARED_GUID_LE="ad4e0edbcce2475a92b517df8c645eb2"
RYU_SHARED_FIRST_LBA_LE="0000780000000000"
RYU_SHARED_LAST_LBA_LE="faffdb0000000000"

DEV="${RYU_LINUX_DEV:-/dev/block/by-name/ryu_linux}"
MNT="${RYU_SHARED_MNT:-/data/local/ryu-shared}"
MAPPER="${RYU_SHARED_MAPPER:-ryu-shared}"
P3_MAP="ryu-shared-p3"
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

# Path of the p3 map $1, or nothing if it is not there.
p3_path() {
    _p=$(dmctl getpath "$1" 2>/dev/null) || return 1
    [ -n "$_p" ] && [ -b "$_p" ] && echo "$_p"
}

# Map only p3. $1 = "ro" or "rw". Prints the block device.
attach_p3() {
    if [ "$1" = ro ]; then _map="$P3_MAP-ro"; _ro="-ro"; else _map="$P3_MAP"; _ro=""; fi
    if ! p3_path "$_map"; then
        dmctl create "$_map" $_ro linear 0 "$RYU_SHARED_SECTORS" "$DEV" "$RYU_SHARED_START_SECTOR" >&2 || return 1
        for _try in 1 2 3 4 5 6 7 8 9 10; do   # ueventd makes the device node a moment later
            p3_path "$_map" && return 0
            sleep 0.2
        done
        dmctl delete "$_map" >/dev/null 2>&1
        return 1
    fi
}

# $1 = "ro" or "rw"
detach_p3() {
    if [ "$1" = ro ]; then _map="$P3_MAP-ro"; else _map="$P3_MAP"; fi
    [ -z "$(p3_path "$_map")" ] || dmctl delete "$_map" >/dev/null 2>&1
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
    _p3=$(attach_p3 ro 2>/dev/null || true)
    [ -n "$_p3" ] || { echo "state=absent"; echo "reason=cannot map p3 of $DEV"; return 0; }
    _hdr=$(probe_p3_header "$_p3" 2>/dev/null || echo error)
    detach_p3 ro || true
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

    _p3=$(attach_p3 rw) || die "cannot map p3 of $DEV"
    _cleanup_init() {
        _dm=$(mapper_path)
        [ -n "$_dm" ] && run_cryptsetup close "$MAPPER" 2>/dev/null || true
        detach_p3 rw || true
    }
    trap _cleanup_init EXIT
    trap 'exit 1' INT TERM

    _hdr=$(probe_p3_header "$_p3" 2>/dev/null || echo error)
    [ "$_hdr" != error ] || die "cannot read p3 header"
    if [ "$_hdr" != empty ] && [ "$FORCE_WIPE" != 1 ]; then
        die "p3 already contains $_hdr data (pass --force-wipe to reinitialize)"
    fi

    _batch=""
    [ "$PASS_STDIN" = 1 ] && _batch="--batch-mode"
    log "Formatting p3 (ryu_shared) with LUKS2 (aes-xts-plain64, 512-bit, 4K sector, argon2id)..."
    if ! run_cryptsetup_key luksFormat $_batch \
            --type luks2 --cipher aes-xts-plain64 --key-size 512 --hash sha256 \
            --sector-size 4096 --pbkdf argon2id --pbkdf-memory 262144 --pbkdf-parallel 4 "$_p3"; then
        log "WARN: argon2id luksFormat failed; retrying with pbkdf2."
        run_cryptsetup_key luksFormat $_batch \
            --type luks2 --cipher aes-xts-plain64 --key-size 512 --hash sha256 \
            --sector-size 4096 --pbkdf pbkdf2 "$_p3" || die "luksFormat failed"
    fi

    run_cryptsetup_key open "$_p3" "$MAPPER" || die "cryptsetup open failed"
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
    _created_p3=0
    _p3=$(p3_path "$P3_MAP" || true)
    if [ -z "$_p3" ]; then
        _p3=$(attach_p3 rw) || die "cannot map p3 of $DEV"
        _created_p3=1
    fi
    _opened_here=0
    _cleanup_unlock() {
        [ "$_opened_here" = 1 ] && run_cryptsetup close "$MAPPER" 2>/dev/null || true
        [ "$_created_p3" = 1 ] && detach_p3 rw || true
    }
    trap _cleanup_unlock EXIT
    trap 'exit 1' INT TERM

    _dm=$(mapper_path)
    if [ -z "$_dm" ]; then
        _hdr=$(probe_p3_header "$_p3" 2>/dev/null || echo error)
        [ "$_hdr" = luks ] || die "p3 is not a LUKS2 volume (state: $_hdr); run init first"
        run_cryptsetup_key open "$_p3" "$MAPPER" || die "unlock failed (wrong passphrase or corrupt header)"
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
    detach_p3 rw || die "could not unmap p3"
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
"*|*"$(printf '\r')"*|*"	"*) die "that file name can't be used" ;;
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
    (umask 077; cat > "$MNT/inbox/linux/.sending-$1") || die "copy failed (is the vault full?)"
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

# --- Cross-slot handoff & boot intent (Shared Contracts #27) ----------------------------------
HANDOFF_MAX_BYTES=65536
HANDOFF_DEFAULT_TTL=300
INTENT_DEFAULT_TTL=600
CLIP_MAX_BYTES=65536
CLIP_DEFAULT_TTL=120
BACKUP_MAX_BYTES=67108864
BACKUP_APPS="kaeru-pass kaeru-notes kaeru-osint kaeru-camera kaeru-recon kaeru-sdr vault"

ensure_handoff_dir() {
    check_no_symlinks
    ba_is_mounted "$MNT" || die "shared vault is locked; unlock it first"
    _hdir="$MNT/handoff"
    [ ! -L "$_hdir" ] || die "refusing symlink at $_hdir"
    mkdir -p "$_hdir" || die "cannot create $_hdir"
    chmod 0700 "$_hdir" 2>/dev/null || true
}

json_esc() {
    # Escape \, ", \t, \r, \n cleanly for JSON string value.
    awk 'BEGIN { ORS="" } {
        s = $0
        gsub(/\\/, "\\\\", s)
        gsub(/"/, "\\\"", s)
        gsub(/\t/, "\\t", s)
        gsub(/\r/, "\\r", s)
        if (NR > 1) printf "\\n"
        printf "%s", s
    }'
}

json_num_field() {
    sed -n "s/.*\"$2\"[[:space:]]*:[[:space:]]*\([0-9][0-9]*\).*/\1/p" "$1" | head -n 1
}

json_str_field() {
    sed -n "s/.*\"$2\"[[:space:]]*:[[:space:]]*\"\([^\"]*\)\".*/\1/p" "$1" | head -n 1
}

# Prints the 64 characters $1 (lowercase hex text) as bytes, each XORed with $2.
hmac_pad() {
    _hp_fmt=""
    for _hp_c in $(printf '%s' "$1" | sed 's/./& /g'); do
        case "$_hp_c" in
            a) _hp_v=97 ;; b) _hp_v=98 ;; c) _hp_v=99 ;; d) _hp_v=100 ;; e) _hp_v=101 ;; f) _hp_v=102 ;;
            *) _hp_v=$((48 + _hp_c)) ;;
        esac
        _hp_v=$((_hp_v ^ $2))
        _hp_fmt="$_hp_fmt\\$((_hp_v / 64))$((_hp_v / 8 % 8))$((_hp_v % 8))"
    done
    printf "$_hp_fmt"
}

# HMAC-SHA256 of standard input with the 64 hex characters in file $1 as the key.
# Android has no openssl or python3, so this uses only sha256sum. The key text is exactly one
# SHA-256 block (64 bytes), which is why it needs neither hashing nor padding.
hmac_sha256_stdin() {
    [ ! -L "$1" ] && [ -f "$1" ] || die "missing HMAC key"
    _hm_key=$(tr -d ' \t\r\n' < "$1")
    valid_hex64_lower "$_hm_key" || die "invalid HMAC key"
    _hm_in=$({ hmac_pad "$_hm_key" 54; cat; } | sha256sum)
    _hm_in=${_hm_in%% *}
    valid_hex64_lower "$_hm_in" || die "cannot compute HMAC"
    _hm_fmt=""
    for _hm_b in $(printf '%s' "$_hm_in" | sed 's/../& /g'); do
        _hm_v=$((0x$_hm_b))
        _hm_fmt="$_hm_fmt\\$((_hm_v / 64))$((_hm_v / 8 % 8))$((_hm_v % 8))"
    done
    _hm_out=$({ hmac_pad "$_hm_key" 92; printf "$_hm_fmt"; } | sha256sum)
    _hm_out=${_hm_out%% *}
    valid_hex64_lower "$_hm_out" || die "cannot compute HMAC"
    echo "$_hm_out"
}

shred_and_rm() {
    _sf="$1"
    [ -e "$_sf" ] && [ ! -L "$_sf" ] || return 0
    _sz=$(stat -c %s "$_sf" 2>/dev/null || echo 0)
    if [ "$_sz" -gt 0 ] 2>/dev/null && [ "$_sz" -le 131072 ]; then
        dd if=/dev/urandom of="$_sf" bs="$_sz" count=1 conv=notrunc 2>/dev/null || true
    fi
    rm -f "$_sf"
}

cmd_handoff_put() {
    _kind="${1:-}"
    case "$_kind" in
        clipboard|url|note) ;;
        *) die "usage: $0 handoff-put <clipboard|url|note> [--ttl <sec>]   (text on stdin)" ;;
    esac
    _ttl="$HANDOFF_DEFAULT_TTL"
    shift
    if [ "${1:-}" = "--ttl" ]; then
        _ttl="${2:-}"
        case "$_ttl" in
            ""|*[!0-9]*) die "invalid ttl '$_ttl'" ;;
        esac
        [ "$_ttl" -ge 1 ] && [ "$_ttl" -le 3600 ] || die "ttl must be 1..3600 seconds"
    fi
    ensure_handoff_dir
    _hf="$MNT/handoff/pending.json"
    [ ! -L "$_hf" ] || die "refusing symlink at $_hf"
    _tmp=$(mktemp "$MNT/handoff/.pending.XXXXXX") || die "cannot create temp handoff file"
    chmod 0600 "$_tmp"
    _raw=$(mktemp "$MNT/handoff/.raw.XXXXXX") || { rm -f "$_tmp"; die "cannot create temp file"; }
    chmod 0600 "$_raw"
    cat > "$_raw" || { rm -f "$_tmp" "$_raw"; die "failed reading stdin"; }
    _bytes=$(stat -c %s "$_raw" 2>/dev/null || echo 0)
    if [ "$_bytes" -gt "$HANDOFF_MAX_BYTES" ]; then
        shred_and_rm "$_raw"; rm -f "$_tmp"
        die "handoff text exceeds $HANDOFF_MAX_BYTES bytes"
    fi
    _esc=$(json_esc < "$_raw")
    shred_and_rm "$_raw"
    _now=$(date +%s)
    if ! printf '{"v":1,"kind":"%s","text":"%s","created_at":%s,"ttl_sec":%s,"origin":"android"}\n' \
            "$_kind" "$_esc" "$_now" "$_ttl" > "$_tmp" ||
        ! mv -f "$_tmp" "$_hf"; then
        shred_and_rm "$_tmp"
        die "cannot write $_hf"
    fi
    echo "handoff=queued"
}

cmd_handoff_get() {
    ensure_handoff_dir
    _hf="$MNT/handoff/pending.json"
    [ ! -L "$_hf" ] || die "refusing symlink at $_hf"
    [ -f "$_hf" ] || exit 1
    _created=$(json_num_field "$_hf" created_at)
    _ttl=$(json_num_field "$_hf" ttl_sec)
    _now=$(date +%s)
    _content=$(cat "$_hf")
    shred_and_rm "$_hf"
    case "$_created:$_ttl" in
        [0-9]*:[0-9]*) ;;
        *) die "malformed handoff payload (removed)" ;;
    esac
    if [ "$_now" -gt $((_created + _ttl)) ]; then
        die "handoff expired (removed)"
    fi
    printf '%s\n' "$_content"
}
cmd_handoff_clear() {
    ensure_handoff_dir
    _hf="$MNT/handoff/pending.json"
    [ ! -L "$_hf" ] || die "refusing symlink at $_hf"
    shred_and_rm "$_hf"
    echo "handoff=cleared"
}

valid_posture() {
    case "$1" in
        normal|hardened|dark|rf|lab|null) return 0 ;;
        *) return 1 ;;
    esac
}

valid_intent_app() {
    case "$1" in
        null|ryuheart|ryu-control|terminal|browser|notes|pass|recon|net|sdr|osint|drop|files|camera|qr|voice|dolphy|glyph|assistant) return 0 ;;
        kaeru-notes|kaeru-pass|kaeru-recon|kaeru-net|kaeru-sdr|kaeru-osint|kaeru-drop|kaeru-files|kaeru-camera|kaeru-qr|kaeru-voice|kaeru-dolphy|kaeru-glyph|kaeru-assistant) return 0 ;;
        *) return 1 ;;
    esac
}

cmd_boot_intent_set() {
    _os="${1:-}"
    _posture="${2:-null}"
    _app="${3:-null}"
    [ -n "$_posture" ] || _posture="null"
    [ -n "$_app" ] || _app="null"
    case "$_os" in
        linux|android) ;;
        *) die "usage: $0 boot-intent-set <linux|android> [posture] [app]" ;;
    esac
    valid_posture "$_posture" || die "invalid posture '$_posture'"
    valid_intent_app "$_app" || die "invalid app '$_app'"
    ensure_handoff_dir
    _if="$MNT/handoff/boot-intent.json"
    _kf="$MNT/handoff/.intent.key"
    [ ! -L "$_if" ] || die "refusing symlink at $_if"
    [ ! -L "$_kf" ] || die "refusing symlink at $_kf"
    if [ ! -f "$_kf" ]; then
        _ktmp=$(mktemp "$MNT/handoff/.key.XXXXXX") || die "cannot create HMAC key"
        chmod 0600 "$_ktmp"
        gen_rand_hex 32 > "$_ktmp"
        valid_hex64_lower "$(tr -d ' \t\r\n' < "$_ktmp")" || { rm -f "$_ktmp"; die "cannot create HMAC key"; }
        mv -f "$_ktmp" "$_kf" || { rm -f "$_ktmp"; die "cannot save HMAC key"; }
    fi
    _now=$(date +%s)
    _nonce=$(gen_rand_hex 16) || die "failed generating nonce"
    case "$_nonce" in ""|*[!0-9a-f]*) die "invalid nonce generated" ;; esac
    _pjson="null"; [ "$_posture" = "null" ] || _pjson="\"$_posture\""
    _ajson="null"; [ "$_app" = "null" ] || _ajson="\"$_app\""
    _mac_in="1|$_os|$_posture|$_app|$_now|$INTENT_DEFAULT_TTL|$_nonce"
    _hmac=$(printf '%s' "$_mac_in" | hmac_sha256_stdin "$_kf") || die "cannot sign the boot intent"
    _tmp=$(mktemp "$MNT/handoff/.intent.XXXXXX") || die "cannot create temp intent file"
    chmod 0600 "$_tmp"
    if ! printf '{"v":1,"target_os":"%s","posture":%s,"app":%s,"created_at":%s,"ttl_sec":%s,"nonce":"%s","hmac":"%s"}\n' \
            "$_os" "$_pjson" "$_ajson" "$_now" "$INTENT_DEFAULT_TTL" "$_nonce" "$_hmac" > "$_tmp" ||
        ! mv -f "$_tmp" "$_if"; then
        shred_and_rm "$_tmp"
        die "cannot write $_if"
    fi
    echo "boot_intent=set"
}

cmd_boot_intent_read() {
    ensure_handoff_dir
    _if="$MNT/handoff/boot-intent.json"
    _kf="$MNT/handoff/.intent.key"
    [ ! -f "$_kf" ] && [ -f "$MNT/handoff/.intent-key" ] && _kf="$MNT/handoff/.intent-key"
    [ ! -L "$_if" ] || die "refusing symlink at $_if"
    [ ! -L "$_kf" ] || die "refusing symlink at $_kf"
    [ -f "$_if" ] || exit 1
    _content=$(cat "$_if")
    _os=$(json_str_field "$_if" target_os)
    _posture=$(json_str_field "$_if" posture)
    [ -n "$_posture" ] || _posture="null"
    _app=$(json_str_field "$_if" app)
    [ -n "$_app" ] || _app="null"
    _created=$(json_num_field "$_if" created_at)
    _ttl=$(json_num_field "$_if" ttl_sec)
    _nonce=$(json_str_field "$_if" nonce)
    _got_hmac=$(json_str_field "$_if" hmac)
    shred_and_rm "$_if"
    case "$_os" in linux|android) ;; *) die "invalid boot-intent target_os (removed)" ;; esac
    valid_posture "$_posture" || die "invalid boot-intent posture (removed)"
    valid_intent_app "$_app" || die "invalid boot-intent app (removed)"
    case "$_created:$_ttl" in [0-9]*:[0-9]*) ;; *) die "malformed boot-intent timestamp (removed)" ;; esac
    _now=$(date +%s)
    [ "$_now" -le $((_created + _ttl)) ] || die "boot-intent expired (removed)"
    [ -f "$_kf" ] || die "no key to check the boot-intent (removed)"
    _want_hmac=$(printf '1|%s|%s|%s|%s|%s|%s' "$_os" "$_posture" "$_app" "$_created" "$_ttl" "$_nonce" \
        | hmac_sha256_stdin "$_kf") || die "cannot check the boot-intent (removed)"
    hmac_equal "$_got_hmac" "$_want_hmac" || die "boot-intent HMAC mismatch (removed)"
    printf '%s\n' "$_content"
}

# --- Cross-OS Ephemeral Encrypted/Authenticated Clipboard Bridge (Wave 3) --------------------
# Stores an HMAC-SHA256-authenticated, TTL-bounded, base64-encoded snippet under
# $MNT/handoff/clip-<slot>.json with 0600 permissions and fail-closed verification.
# Never logs snippet contents or passes snippet/key material in argv.

valid_clip_slot() {
    case "${1:-}" in
        ""|.*|*[!A-Za-z0-9_-]*) return 1 ;;
    esac
    [ "${#1}" -le 32 ]
}

valid_clip_label() {
    case "${1:-}" in
        ""|*[!A-Za-z0-9._\ -]*) return 1 ;;
    esac
    [ "${#1}" -le 64 ]
}

valid_hex64_lower() {
    case "${1:-}" in
        *[!0-9a-f]*) return 1 ;;
    esac
    [ "${#1}" -eq 64 ]
}

clip_path_for_slot() {
    _cp_slot="$1"
    valid_clip_slot "$_cp_slot" || die "invalid clipboard slot '$_cp_slot'"
    _cp_file="$MNT/handoff/clip-$_cp_slot.json"
    [ ! -L "$_cp_file" ] || die "refusing symlink at $_cp_file"
    case "$_cp_file" in
        "$MNT/handoff/clip-"*.json) ;;
        *) die "clipboard path escaped handoff dir" ;;
    esac
    echo "$_cp_file"
}

gen_rand_hex() {
    _nbytes="$1"
    if command -v python3 >/dev/null 2>&1; then
        python3 -I -c 'import secrets,sys; print(secrets.token_hex(int(sys.argv[1])))' "$_nbytes"
    elif command -v openssl >/dev/null 2>&1; then
        openssl rand -hex "$_nbytes"
    else
        od -An -N"$_nbytes" -tx1 /dev/urandom 2>/dev/null | tr -d ' \t\r\n'
    fi
}

ensure_clip_key() {
    _ckf="$MNT/handoff/.clip.key"
    [ ! -L "$_ckf" ] || die "refusing symlink at $_ckf"
    if [ ! -f "$_ckf" ]; then
        _ktmp=$(mktemp "$MNT/handoff/.clipkey.XXXXXX") || die "cannot create clipboard HMAC key"
        chmod 0600 "$_ktmp" || { rm -f "$_ktmp"; die "cannot chmod clipboard HMAC key"; }
        gen_rand_hex 32 > "$_ktmp" \
            || { rm -f "$_ktmp"; die "cannot generate clipboard HMAC key"; }
        _khex=$(tr -d ' \t\r\n' < "$_ktmp")
        if ! valid_hex64_lower "$_khex"; then
            shred_and_rm "$_ktmp"
            die "failed to generate valid 32-byte clipboard HMAC key"
        fi
        printf '%s\n' "$_khex" > "$_ktmp" || { shred_and_rm "$_ktmp"; die "cannot write clipboard HMAC key"; }
        mv -f "$_ktmp" "$_ckf" || { shred_and_rm "$_ktmp"; die "cannot save clipboard HMAC key"; }
    fi
    _kmode=$(stat -c '%a' "$_ckf" 2>/dev/null || echo "")
    [ "$_kmode" = "600" ] || die "refusing clipboard HMAC key with unsafe mode '${_kmode:-unknown}' (expected 600)"
    echo "$_ckf"
}

hmac_equal() {
    _he_a="$1"
    _he_b="$2"
    valid_hex64_lower "$_he_a" || return 1
    valid_hex64_lower "$_he_b" || return 1
    if command -v python3 >/dev/null 2>&1; then
        python3 -I -c 'import hmac,sys; sys.exit(0 if hmac.compare_digest(sys.argv[1], sys.argv[2]) else 1)' "$_he_a" "$_he_b"
    else
        [ "$_he_a" = "$_he_b" ]
    fi
}

b64_encode_file() {
    if command -v base64 >/dev/null 2>&1; then
        base64 < "$1" | tr -d '\r\n '
    elif command -v python3 >/dev/null 2>&1; then
        python3 -I -c 'import base64,sys; sys.stdout.write(base64.b64encode(open(sys.argv[1],"rb").read()).decode("ascii"))' "$1"
    else
        die "need base64 or python3 for clipboard encoding"
    fi
}

b64_decode_stdout() {
    _b64="$1"
    if command -v base64 >/dev/null 2>&1; then
        printf '%s' "$_b64" | base64 -d
    elif command -v python3 >/dev/null 2>&1; then
        printf '%s' "$_b64" | python3 -I -c 'import base64,sys; sys.stdout.buffer.write(base64.b64decode(sys.stdin.read().strip(), validate=True))'
    else
        die "need base64 or python3 for clipboard decoding"
    fi
}

json_bool_field() {
    sed -nE "s/.*\"$2\"[[:space:]]*:[[:space:]]*(true|false).*/\1/p" "$1" | head -n 1
}

cmd_clip_put() {
    _slot="default"
    _ttl="$CLIP_DEFAULT_TTL"
    _once=0
    _origin="android"
    _label="snippet"
    while [ $# -gt 0 ]; do
        case "$1" in
            --slot)
                [ $# -ge 2 ] || die "--slot requires a value"
                _slot="$2"; shift 2 ;;
            --ttl)
                [ $# -ge 2 ] || die "--ttl requires seconds"
                _ttl="$2"; shift 2 ;;
            --once)
                _once=1; shift ;;
            --origin)
                [ $# -ge 2 ] || die "--origin requires android or linux"
                _origin="$2"; shift 2 ;;
            --label)
                [ $# -ge 2 ] || die "--label requires a value"
                _label="$2"; shift 2 ;;
            *)
                die "usage: $0 clip-put [--slot <name>] [--ttl <sec>] [--once] [--origin <android|linux>] [--label <label>]   (data on stdin)" ;;
        esac
    done
    valid_clip_slot "$_slot" || die "invalid clipboard slot '$_slot'"
    case "$_ttl" in
        ""|*[!0-9]*) die "invalid ttl '$_ttl'" ;;
    esac
    [ "$_ttl" -ge 1 ] && [ "$_ttl" -le 3600 ] || die "ttl must be 1..3600 seconds"
    case "$_origin" in
        android|linux) ;;
        *) die "invalid origin '$_origin'" ;;
    esac
    valid_clip_label "$_label" || die "invalid clipboard label"

    ensure_handoff_dir
    _cf=$(clip_path_for_slot "$_slot") || exit 1
    _kf=$(ensure_clip_key) || exit 1
    _raw=$(mktemp "$MNT/handoff/.clipraw.XXXXXX") || die "cannot create temp clipboard file"
    _tmp=$(mktemp "$MNT/handoff/.clip.XXXXXX") || { shred_and_rm "$_raw"; die "cannot create temp clipboard file"; }
    chmod 0600 "$_raw" "$_tmp" || { shred_and_rm "$_raw"; shred_and_rm "$_tmp"; die "cannot chmod temp clipboard file"; }
    if ! cat > "$_raw"; then
        shred_and_rm "$_raw"; shred_and_rm "$_tmp"
        die "failed reading clipboard stdin"
    fi
    _bytes=$(stat -c %s "$_raw" 2>/dev/null || echo 0)
    if [ "$_bytes" -gt "$CLIP_MAX_BYTES" ]; then
        shred_and_rm "$_raw"; shred_and_rm "$_tmp"
        die "clipboard snippet exceeds $CLIP_MAX_BYTES bytes"
    fi
    _b64=$(b64_encode_file "$_raw") || { shred_and_rm "$_raw"; shred_and_rm "$_tmp"; die "failed encoding clipboard snippet"; }
    shred_and_rm "$_raw"
    _now=$(date +%s)
    _nonce=$(gen_rand_hex 16) || { shred_and_rm "$_tmp"; die "failed generating nonce"; }
    case "$_nonce" in ""|*[!0-9a-f]*) shred_and_rm "$_tmp"; die "invalid nonce generated" ;; esac
    _once_json="false"; [ "$_once" = 1 ] && _once_json="true"
    _hmac=$(printf '1|%s|%s|%s|%s|%s|%s|%s' \
        "$_origin" "$_label" "$_once" "$_now" "$_ttl" "$_nonce" "$_b64" | hmac_sha256_stdin "$_kf") \
        || { shred_and_rm "$_tmp"; die "failed computing clipboard HMAC"; }
    valid_hex64_lower "$_hmac" || { shred_and_rm "$_tmp"; die "invalid clipboard HMAC output"; }
    if ! printf '{"v":1,"origin":"%s","label":"%s","once":%s,"created_at":%s,"ttl_sec":%s,"nonce":"%s","data_b64":"%s","hmac":"%s"}\n' \
            "$_origin" "$_label" "$_once_json" "$_now" "$_ttl" "$_nonce" "$_b64" "$_hmac" > "$_tmp" ||
        ! chmod 0600 "$_tmp" ||
        ! mv -f "$_tmp" "$_cf"; then
        shred_and_rm "$_tmp"
        die "cannot write $_cf"
    fi
    echo "clip=stored slot=$_slot once=$_once_json ttl=$_ttl bytes=$_bytes"
}

cmd_clip_get() {
    _slot="default"
    _force_once=0
    _raw_out=0
    while [ $# -gt 0 ]; do
        case "$1" in
            --slot)
                [ $# -ge 2 ] || die "--slot requires a value"
                _slot="$2"; shift 2 ;;
            --once)
                _force_once=1; shift ;;
            --raw)
                _raw_out=1; shift ;;
            *)
                die "usage: $0 clip-get [--slot <name>] [--once] [--raw]" ;;
        esac
    done
    valid_clip_slot "$_slot" || die "invalid clipboard slot '$_slot'"
    ensure_handoff_dir
    _cf=$(clip_path_for_slot "$_slot") || exit 1
    _kf="$MNT/handoff/.clip.key"
    [ ! -L "$_kf" ] || die "refusing symlink at $_kf"
    [ -f "$_cf" ] || exit 1
    _cmode=$(stat -c '%a' "$_cf" 2>/dev/null || echo "")
    if [ "$_cmode" != "600" ]; then
        die "refusing clipboard snippet with unsafe mode '${_cmode:-unknown}' (expected 600)"
    fi
    if [ ! -f "$_kf" ]; then
        shred_and_rm "$_cf"
        die "missing clipboard HMAC key (fail-closed; snippet removed)"
    fi
    _kmode=$(stat -c '%a' "$_kf" 2>/dev/null || echo "")
    [ "$_kmode" = "600" ] || die "refusing clipboard HMAC key with unsafe mode '${_kmode:-unknown}' (expected 600)"

    _ver=$(json_num_field "$_cf" v)
    _origin=$(json_str_field "$_cf" origin)
    _label=$(json_str_field "$_cf" label)
    _once_json=$(json_bool_field "$_cf" once)
    _created=$(json_num_field "$_cf" created_at)
    _ttl=$(json_num_field "$_cf" ttl_sec)
    _nonce=$(json_str_field "$_cf" nonce)
    _b64=$(json_str_field "$_cf" data_b64)
    _got_hmac=$(json_str_field "$_cf" hmac)
    _content=$(cat "$_cf")

    _once_num=0
    case "$_once_json" in
        true) _once_num=1 ;;
        false) _once_num=0 ;;
        *) shred_and_rm "$_cf"; die "malformed clipboard once flag (removed)" ;;
    esac
    [ "$_ver" = "1" ] || { shred_and_rm "$_cf"; die "unsupported clipboard version (removed)"; }
    case "$_origin" in android|linux) ;; *) shred_and_rm "$_cf"; die "invalid clipboard origin (removed)" ;; esac
    valid_clip_label "$_label" || { shred_and_rm "$_cf"; die "invalid clipboard label (removed)"; }
    case "$_created:$_ttl" in [0-9]*:[0-9]*) ;; *) shred_and_rm "$_cf"; die "malformed clipboard timestamp (removed)" ;; esac
    [ "$_ttl" -ge 1 ] && [ "$_ttl" -le 3600 ] || { shred_and_rm "$_cf"; die "invalid clipboard ttl (removed)"; }
    case "$_nonce" in ""|*[!0-9a-f]*) shred_and_rm "$_cf"; die "invalid clipboard nonce (removed)" ;; esac
    case "$_b64" in *[!A-Za-z0-9+/=]*) shred_and_rm "$_cf"; die "invalid clipboard encoding (removed)" ;; esac
    valid_hex64_lower "$_got_hmac" || { shred_and_rm "$_cf"; die "invalid clipboard HMAC format (removed)"; }

    _want_hmac=$(printf '1|%s|%s|%s|%s|%s|%s|%s' \
        "$_origin" "$_label" "$_once_num" "$_created" "$_ttl" "$_nonce" "$_b64" | hmac_sha256_stdin "$_kf") \
        || { shred_and_rm "$_cf"; die "clipboard HMAC verification error (removed)"; }
    if ! hmac_equal "$_got_hmac" "$_want_hmac"; then
        shred_and_rm "$_cf"
        die "clipboard HMAC mismatch (removed)"
    fi

    _now=$(date +%s)
    if [ "$_now" -gt $((_created + _ttl)) ]; then
        shred_and_rm "$_cf"
        die "clipboard snippet expired (removed)"
    fi

    if [ "$_once_num" = 1 ] || [ "$_force_once" = 1 ]; then
        shred_and_rm "$_cf"
    fi

    if [ "$_raw_out" = 1 ]; then
        b64_decode_stdout "$_b64" || die "clipboard base64 decode failed"
    else
        printf '%s\n' "$_content"
    fi
}

cmd_clip_clear() {
    _slot="default"
    while [ $# -gt 0 ]; do
        case "$1" in
            --slot)
                [ $# -ge 2 ] || die "--slot requires a value"
                _slot="$2"; shift 2 ;;
            *)
                die "usage: $0 clip-clear [--slot <name>]" ;;
        esac
    done
    valid_clip_slot "$_slot" || die "invalid clipboard slot '$_slot'"
    ensure_handoff_dir
    _cf=$(clip_path_for_slot "$_slot") || exit 1
    shred_and_rm "$_cf"
    echo "clip=cleared slot=$_slot"
}

# --- Cross-OS Encrypted Vault Backup & Snapshot Manager (Wave 4) -----------------------------
# Stores encrypted snapshot blobs verbatim under $MNT/backups/<app>/<id>.bak (mode 0600) with
# HMAC-SHA256-authenticated companion manifests <id>.manifest.json (mode 0600) keyed by
# $MNT/backups/.backup.key (mode 0600). Never decrypts or logs vault contents.

valid_backup_app() {
    case "${1:-}" in
        kaeru-pass|kaeru-notes|kaeru-osint|kaeru-camera|kaeru-recon|kaeru-sdr|vault) return 0 ;;
        *) return 1 ;;
    esac
}

valid_backup_id() {
    case "${1:-}" in
        ""|.*|*..*|*[!A-Za-z0-9._-]*) return 1 ;;
    esac
    [ "${#1}" -le 64 ]
}

ensure_backup_dir() {
    check_no_symlinks
    ba_is_mounted "$MNT" || die "shared vault is locked; unlock it first"
    _broot="$MNT/backups"
    [ ! -L "$_broot" ] || die "refusing symlink at $_broot"
    mkdir -p "$_broot" || die "cannot create $_broot"
    chmod 0700 "$_broot" 2>/dev/null || true
}

ensure_backup_app_dir() {
    _bapp="$1"
    valid_backup_app "$_bapp" || die "disallowed backup app '$_bapp'"
    ensure_backup_dir
    _badir="$MNT/backups/$_bapp"
    [ ! -L "$_badir" ] || die "refusing symlink at $_badir"
    mkdir -p "$_badir" || die "cannot create $_badir"
    chmod 0700 "$_badir" 2>/dev/null || true
    case "$_badir" in
        "$MNT/backups/"*) ;;
        *) die "backup path escaped backups root" ;;
    esac
    echo "$_badir"
}

ensure_backup_key() {
    ensure_backup_dir
    _bkf="$MNT/backups/.backup.key"
    [ ! -L "$_bkf" ] || die "refusing symlink at $_bkf"
    if [ ! -f "$_bkf" ]; then
        _bktmp=$(mktemp "$MNT/backups/.backupkey.XXXXXX") || die "cannot create backup HMAC key"
        chmod 0600 "$_bktmp" || { rm -f "$_bktmp"; die "cannot chmod backup HMAC key"; }
        gen_rand_hex 32 > "$_bktmp" || { rm -f "$_bktmp"; die "cannot generate backup HMAC key"; }
        _bkhex=$(tr -d ' \t\r\n' < "$_bktmp")
        if ! valid_hex64_lower "$_bkhex"; then
            shred_and_rm "$_bktmp"
            die "failed to generate valid 32-byte backup HMAC key"
        fi
        printf '%s\n' "$_bkhex" > "$_bktmp" || { shred_and_rm "$_bktmp"; die "cannot write backup HMAC key"; }
        mv -f "$_bktmp" "$_bkf" || { shred_and_rm "$_bktmp"; die "cannot save backup HMAC key"; }
    fi
    _bkmode=$(stat -c '%a' "$_bkf" 2>/dev/null || echo "")
    [ "$_bkmode" = "600" ] || die "refusing backup HMAC key with unsafe mode '${_bkmode:-unknown}' (expected 600)"
    echo "$_bkf"
}

sha256_file() {
    if command -v sha256sum >/dev/null 2>&1; then
        sha256sum "$1" | awk '{print $1}'
    elif command -v python3 >/dev/null 2>&1; then
        python3 -I -c 'import hashlib,sys; h=hashlib.sha256()
with open(sys.argv[1],"rb") as f:
    for c in iter(lambda:f.read(65536),b""): h.update(c)
print(h.hexdigest())' "$1"
    else
        die "need sha256sum or python3 for backup checksums"
    fi
}

shred_or_rm() {
    _sor="$1"
    [ -e "$_sor" ] && [ ! -L "$_sor" ] || return 0
    if command -v shred >/dev/null 2>&1; then
        shred -u -n 1 "$_sor" 2>/dev/null && return 0
    fi
    shred_and_rm "$_sor"
}

cmd_backup_put() {
    _app=""
    _origin="android"
    _id=""
    _id_set=0
    _src_file=""
    while [ $# -gt 0 ]; do
        case "$1" in
            --app)
                [ $# -ge 2 ] || die "--app requires a value"
                _app="$2"; shift 2 ;;
            --origin)
                [ $# -ge 2 ] || die "--origin requires android or linux"
                _origin="$2"; shift 2 ;;
            --id)
                [ $# -ge 2 ] || die "--id requires a value"
                _id="$2"; _id_set=1; shift 2 ;;
            --file)
                [ $# -ge 2 ] || die "--file requires a path"
                _src_file="$2"; shift 2 ;;
            *)
                die "usage: $0 backup-put --app <app> [--origin <android|linux>] [--id <id>] [--file <path>]   (blob on stdin if --file omitted)" ;;
        esac
    done
    valid_backup_app "$_app" || die "disallowed backup app '$_app'"
    case "$_origin" in android|linux) ;; *) die "invalid origin '$_origin'" ;; esac
    if [ "$_id_set" = 0 ]; then
        _ts_id=$(date -u +%Y%m%dT%H%M%SZ)
        _rand_id=$(gen_rand_hex 4) || die "failed generating backup id"
        _id="${_ts_id}-${_rand_id}"
    fi
    valid_backup_id "$_id" || die "invalid backup id '$_id'"

    _adir=$(ensure_backup_app_dir "$_app") || exit 1
    _kf=$(ensure_backup_key) || exit 1
    _fname="${_id}.bak"
    _bak="$_adir/$_fname"
    _man="$_adir/${_id}.manifest.json"
    [ ! -L "$_bak" ] || die "refusing symlink at $_bak"
    [ ! -L "$_man" ] || die "refusing symlink at $_man"
    [ ! -e "$_bak" ] && [ ! -e "$_man" ] || die "backup id '$_id' already exists for $_app"

    _btmp=$(mktemp "$_adir/.bak.XXXXXX") || die "cannot create temp snapshot file"
    _mtmp=$(mktemp "$_adir/.man.XXXXXX") || { shred_or_rm "$_btmp"; die "cannot create temp manifest file"; }
    chmod 0600 "$_btmp" "$_mtmp" || { shred_or_rm "$_btmp"; shred_or_rm "$_mtmp"; die "cannot chmod temp backup files"; }

    _limit=$((BACKUP_MAX_BYTES + 1))
    if [ -n "$_src_file" ]; then
        case "$_src_file" in
            /*) ;;
            *) shred_or_rm "$_btmp"; shred_or_rm "$_mtmp"; die "backup source file must be an absolute path" ;;
        esac
        case "$_src_file" in
            *..*) shred_or_rm "$_btmp"; shred_or_rm "$_mtmp"; die "refusing '..' in backup source path" ;;
        esac
        _check_path="$_src_file"
        while [ "$_check_path" != "/" ] && [ "$_check_path" != "." ]; do
            if [ -L "$_check_path" ]; then
                shred_or_rm "$_btmp"; shred_or_rm "$_mtmp"
                die "refusing symlink in backup source path: $_check_path"
            fi
            _next=$(dirname "$_check_path")
            [ "$_next" != "$_check_path" ] || break
            _check_path="$_next"
        done
        [ -f "$_src_file" ] || { shred_or_rm "$_btmp"; shred_or_rm "$_mtmp"; die "backup source file not found"; }
        head -c "$_limit" "$_src_file" > "$_btmp" || { shred_or_rm "$_btmp"; shred_or_rm "$_mtmp"; die "failed reading backup source file"; }
    else
        head -c "$_limit" > "$_btmp" || { shred_or_rm "$_btmp"; shred_or_rm "$_mtmp"; die "failed reading backup stdin"; }
    fi

    _bytes=$(stat -c %s "$_btmp" 2>/dev/null || echo 0)
    if [ "$_bytes" -le 0 ] 2>/dev/null; then
        shred_or_rm "$_btmp"; shred_or_rm "$_mtmp"
        die "refusing empty backup snapshot"
    fi
    if [ "$_bytes" -gt "$BACKUP_MAX_BYTES" ] 2>/dev/null; then
        shred_or_rm "$_btmp"; shred_or_rm "$_mtmp"
        die "backup snapshot exceeds $BACKUP_MAX_BYTES bytes"
    fi

    _sha=$(sha256_file "$_btmp") || { shred_or_rm "$_btmp"; shred_or_rm "$_mtmp"; die "failed hashing snapshot"; }
    valid_hex64_lower "$_sha" || { shred_or_rm "$_btmp"; shred_or_rm "$_mtmp"; die "invalid sha256 output"; }
    _created_at=$(date -u +%Y-%m-%dT%H:%M:%SZ)
    _created_epoch=$(date +%s)
    _hmac=$(printf '1|%s|%s|%s|%s|%s|%s|%s|%s' \
        "$_app" "$_id" "$_fname" "$_origin" "$_created_at" "$_created_epoch" "$_bytes" "$_sha" | hmac_sha256_stdin "$_kf") \
        || { shred_or_rm "$_btmp"; shred_or_rm "$_mtmp"; die "failed computing backup HMAC"; }
    valid_hex64_lower "$_hmac" || { shred_or_rm "$_btmp"; shred_or_rm "$_mtmp"; die "invalid backup HMAC output"; }

    if ! printf '{"v":1,"app":"%s","id":"%s","file":"%s","origin":"%s","created_at":"%s","created_epoch":%s,"bytes":%s,"sha256":"%s","hmac":"%s"}\n' \
            "$_app" "$_id" "$_fname" "$_origin" "$_created_at" "$_created_epoch" "$_bytes" "$_sha" "$_hmac" > "$_mtmp" ||
        ! chmod 0600 "$_btmp" "$_mtmp" ||
        ! mv -f "$_btmp" "$_bak"; then
        shred_or_rm "$_btmp"; shred_or_rm "$_mtmp"
        die "cannot save backup snapshot"
    fi
    if ! mv -f "$_mtmp" "$_man"; then
        shred_or_rm "$_mtmp"
        shred_or_rm "$_bak"
        die "cannot save backup manifest"
    fi
    echo "backup=stored app=$_app id=$_id bytes=$_bytes sha256=$_sha"
}

cmd_backup_list() {
    _filter_app=""
    while [ $# -gt 0 ]; do
        case "$1" in
            --app)
                [ $# -ge 2 ] || die "--app requires a value"
                _filter_app="$2"; shift 2 ;;
            *)
                die "usage: $0 backup-list [--app <app>]" ;;
        esac
    done
    ensure_backup_dir
    if [ -n "$_filter_app" ]; then
        valid_backup_app "$_filter_app" || die "disallowed backup app '$_filter_app'"
        _apps="$_filter_app"
    else
        _apps="$BACKUP_APPS"
    fi
    for _a in $_apps; do
        _adir="$MNT/backups/$_a"
        [ ! -L "$_adir" ] || die "refusing symlink at $_adir"
        [ -d "$_adir" ] || continue
        for _mf in "$_adir"/*.manifest.json; do
            [ -e "$_mf" ] || [ -L "$_mf" ] || continue
            [ ! -L "$_mf" ] || die "refusing symlink at $_mf"
            [ -f "$_mf" ] || continue
            cat "$_mf"
        done
    done
}

cmd_backup_verify() {
    _filter_app=""
    _filter_id=""
    while [ $# -gt 0 ]; do
        case "$1" in
            --app)
                [ $# -ge 2 ] || die "--app requires a value"
                _filter_app="$2"; shift 2 ;;
            --id)
                [ $# -ge 2 ] || die "--id requires a value"
                _filter_id="$2"; shift 2 ;;
            *)
                die "usage: $0 backup-verify [--app <app>] [--id <id>]" ;;
        esac
    done
    if [ -n "$_filter_app" ]; then
        valid_backup_app "$_filter_app" || die "disallowed backup app '$_filter_app'"
        _apps="$_filter_app"
    else
        _apps="$BACKUP_APPS"
    fi
    if [ -n "$_filter_id" ]; then
        valid_backup_id "$_filter_id" || die "invalid backup id '$_filter_id'"
        [ -n "$_filter_app" ] || die "--id requires --app"
    fi

    ensure_backup_dir
    _kf="$MNT/backups/.backup.key"
    [ ! -L "$_kf" ] || die "refusing symlink at $_kf"
    _checked=0
    _ok=0
    _failed=0

    _key_ok=1
    if [ ! -f "$_kf" ]; then
        _key_ok=0
        _key_err="missing_backup_key"
    else
        _kmode=$(stat -c '%a' "$_kf" 2>/dev/null || echo "")
        if [ "$_kmode" != "600" ]; then
            _key_ok=0
            _key_err="unsafe_key_mode_${_kmode:-unknown}"
        fi
    fi

    for _vapp in $_apps; do
        _adir="$MNT/backups/$_vapp"
        [ ! -L "$_adir" ] || { echo "FAIL app=$_vapp id=- reason=symlink_app_dir"; _failed=$((_failed + 1)); continue; }
        [ -d "$_adir" ] || continue

        # Verify each manifest (or only --id when requested).
        if [ -n "$_filter_id" ]; then
            _mfiles="$_adir/${_filter_id}.manifest.json"
            if [ ! -e "$_mfiles" ] && [ ! -L "$_mfiles" ]; then
                echo "FAIL app=$_vapp id=$_filter_id reason=missing_manifest"
                _checked=$((_checked + 1))
                _failed=$((_failed + 1))
                continue
            fi
        else
            _mfiles="$_adir"/*.manifest.json
        fi

        for _mf in $_mfiles; do
            [ -e "$_mf" ] || [ -L "$_mf" ] || continue
            _base=$(basename "$_mf" .manifest.json)
            _checked=$((_checked + 1))
            if [ -L "$_mf" ]; then
                echo "FAIL app=$_vapp id=$_base reason=symlink_manifest"
                _failed=$((_failed + 1)); continue
            fi
            if [ "$_key_ok" != 1 ]; then
                echo "FAIL app=$_vapp id=$_base reason=$_key_err"
                _failed=$((_failed + 1)); continue
            fi
            _mmode=$(stat -c '%a' "$_mf" 2>/dev/null || echo "")
            if [ "$_mmode" != "600" ]; then
                echo "FAIL app=$_vapp id=$_base reason=unsafe_manifest_mode_${_mmode:-unknown}"
                _failed=$((_failed + 1)); continue
            fi
            _ver=$(json_num_field "$_mf" v)
            _mapp=$(json_str_field "$_mf" app)
            _mid=$(json_str_field "$_mf" id)
            _mfile=$(json_str_field "$_mf" file)
            _morig=$(json_str_field "$_mf" origin)
            _mcat=$(json_str_field "$_mf" created_at)
            _mep=$(json_num_field "$_mf" created_epoch)
            _mbytes=$(json_num_field "$_mf" bytes)
            _msha=$(json_str_field "$_mf" sha256)
            _mhmac=$(json_str_field "$_mf" hmac)

            if [ "$_ver" != "1" ] || [ "$_mapp" != "$_vapp" ] || [ "$_mid" != "$_base" ] || [ "$_mfile" != "${_base}.bak" ]; then
                echo "FAIL app=$_vapp id=$_base reason=malformed_manifest"
                _failed=$((_failed + 1)); continue
            fi
            case "$_morig" in android|linux) ;; *) echo "FAIL app=$_vapp id=$_base reason=invalid_origin"; _failed=$((_failed + 1)); continue ;; esac
            if ! valid_backup_id "$_mid" || ! valid_hex64_lower "$_msha" || ! valid_hex64_lower "$_mhmac"; then
                echo "FAIL app=$_vapp id=$_base reason=invalid_manifest_fields"
                _failed=$((_failed + 1)); continue
            fi
            case "$_mep:$_mbytes" in [0-9]*:[0-9]*) ;; *) echo "FAIL app=$_vapp id=$_base reason=invalid_manifest_numbers"; _failed=$((_failed + 1)); continue ;; esac

            _want_hmac=$(printf '1|%s|%s|%s|%s|%s|%s|%s|%s' \
                "$_mapp" "$_mid" "$_mfile" "$_morig" "$_mcat" "$_mep" "$_mbytes" "$_msha" | hmac_sha256_stdin "$_kf") \
                || { echo "FAIL app=$_vapp id=$_base reason=hmac_error"; _failed=$((_failed + 1)); continue; }
            if ! hmac_equal "$_mhmac" "$_want_hmac"; then
                echo "FAIL app=$_vapp id=$_base reason=hmac_mismatch"
                _failed=$((_failed + 1)); continue
            fi

            _bf="$_adir/$_mfile"
            if [ -L "$_bf" ]; then
                echo "FAIL app=$_vapp id=$_base reason=symlink_snapshot"
                _failed=$((_failed + 1)); continue
            fi
            if [ ! -f "$_bf" ]; then
                echo "FAIL app=$_vapp id=$_base reason=missing_snapshot"
                _failed=$((_failed + 1)); continue
            fi
            _bmode=$(stat -c '%a' "$_bf" 2>/dev/null || echo "")
            if [ "$_bmode" != "600" ]; then
                echo "FAIL app=$_vapp id=$_base reason=unsafe_snapshot_mode_${_bmode:-unknown}"
                _failed=$((_failed + 1)); continue
            fi
            _actual_bytes=$(stat -c %s "$_bf" 2>/dev/null || echo -1)
            if [ "$_actual_bytes" != "$_mbytes" ]; then
                echo "FAIL app=$_vapp id=$_base reason=size_mismatch"
                _failed=$((_failed + 1)); continue
            fi
            _actual_sha=$(sha256_file "$_bf") || { echo "FAIL app=$_vapp id=$_base reason=sha256_error"; _failed=$((_failed + 1)); continue; }
            if ! hmac_equal "$_actual_sha" "$_msha"; then
                echo "FAIL app=$_vapp id=$_base reason=sha256_mismatch"
                _failed=$((_failed + 1)); continue
            fi
            echo "OK app=$_vapp id=$_base bytes=$_actual_bytes"
            _ok=$((_ok + 1))
        done

        # Detect orphaned .bak files without a manifest (only in full app scan).
        if [ -z "$_filter_id" ]; then
            for _bf in "$_adir"/*.bak; do
                [ -e "$_bf" ] || [ -L "$_bf" ] || continue
                _base=$(basename "$_bf" .bak)
                if [ ! -e "$_adir/${_base}.manifest.json" ]; then
                    echo "FAIL app=$_vapp id=$_base reason=orphan_snapshot"
                    _checked=$((_checked + 1))
                    _failed=$((_failed + 1))
                fi
            done
        fi
    done

    echo "checked=$_checked ok=$_ok failed=$_failed"
    [ "$_failed" -eq 0 ]
}

cmd_backup_prune() {
    _app=""
    _keep=""
    while [ $# -gt 0 ]; do
        case "$1" in
            --app)
                [ $# -ge 2 ] || die "--app requires a value"
                _app="$2"; shift 2 ;;
            --keep)
                [ $# -ge 2 ] || die "--keep requires an integer >= 1"
                _keep="$2"; shift 2 ;;
            *)
                die "usage: $0 backup-prune --app <app> --keep <N>" ;;
        esac
    done
    valid_backup_app "$_app" || die "disallowed backup app '$_app'"
    case "$_keep" in ""|*[!0-9]*) die "invalid --keep value '$_keep'" ;; esac
    [ "$_keep" -ge 1 ] && [ "$_keep" -le 1000 ] || die "--keep must be 1..1000"

    ensure_backup_dir
    _adir="$MNT/backups/$_app"
    [ ! -L "$_adir" ] || die "refusing symlink at $_adir"
    if [ ! -d "$_adir" ]; then
        echo "pruned=0 kept=0 app=$_app"
        return 0
    fi

    _list_tmp=$(mktemp "$MNT/backups/.prune.XXXXXX") || die "cannot create temp prune list"
    trap 'rm -f "$_list_tmp"' EXIT
    trap 'rm -f "$_list_tmp"; exit 1' INT TERM
    chmod 0600 "$_list_tmp"
    for _mf in "$_adir"/*.manifest.json; do
        [ -f "$_mf" ] && [ ! -L "$_mf" ] || continue
        _id=$(basename "$_mf" .manifest.json)
        valid_backup_id "$_id" || continue
        _ep=$(json_num_field "$_mf" created_epoch)
        case "$_ep" in ""|*[!0-9]*) _ep=0 ;; esac
        printf '%012d %s\n' "$_ep" "$_id" >> "$_list_tmp"
    done
    _total=$(wc -l < "$_list_tmp" | tr -d '[:space:]')
    _pruned=0
    if [ "$_total" -gt "$_keep" ]; then
        _drop=$((_total - _keep))
        sort "$_list_tmp" | head -n "$_drop" | while IFS=' ' read -r _ep _id; do
            [ -n "$_id" ] || continue
            shred_or_rm "$_adir/${_id}.bak"
            shred_or_rm "$_adir/${_id}.manifest.json"
        done
        _pruned="$_drop"
    fi
    rm -f "$_list_tmp"
    trap - EXIT INT TERM
    _kept=$((_total - _pruned))
    echo "pruned=$_pruned kept=$_kept app=$_app"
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
    drop)            inbox_file "$@"; rm -f "$_f" || die "cannot remove it" ;;
    handoff-put)     cmd_handoff_put "$@" ;;
    handoff-get)     cmd_handoff_get "$@" ;;
    handoff-clear)   cmd_handoff_clear "$@" ;;
    clip-put)        cmd_clip_put "$@" ;;
    clip-get)        cmd_clip_get "$@" ;;
    clip-clear)      cmd_clip_clear "$@" ;;
    backup-put)      cmd_backup_put "$@" ;;
    backup-list)     cmd_backup_list "$@" ;;
    backup-verify)   cmd_backup_verify "$@" ;;
    backup-prune)    cmd_backup_prune "$@" ;;
    boot-intent-set) cmd_boot_intent_set "$@" ;;
    boot-intent-read) cmd_boot_intent_read "$@" ;;
    *) die "usage: $0 [--stdin] <status|init [--force-wipe]|unlock|lock [--force]|migrate <name> [--keep-local]|put <id>|commit <id> <bytes> <name>|inbox|fetch <name>|drop <name>|handoff-put|handoff-get|handoff-clear|clip-put|clip-get|clip-clear|backup-put|backup-list|backup-verify|backup-prune|boot-intent-set|boot-intent-read>" ;;
esac
