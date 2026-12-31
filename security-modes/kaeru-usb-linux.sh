#!/system/bin/sh
# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: GPL-3.0-only
# Android-side Linux USB Field Kit installer (/system_ext/bin/kaeru-usb-linux).
# Strictly POSIX sh/mksh + sha256sum + ryu-sparse-write (NO openssl, NO python3, NO secrets in argv).
#
# Usage:
#   kaeru-usb-linux --list [--usb-root <dir>]
#   kaeru-usb-linux --verify <kit_dir>
#   kaeru-usb-linux --install <kit_dir> [--dry-run] [--root <fake_root>] [--slot-suffix <_a|_b>]

PATH="/system_ext/bin:/system/bin:/vendor/bin:${PATH:-/system/bin}"
export PATH

SPARSE_WRITER="${KAERU_SPARSE_WRITER:-/system_ext/bin/ryu-sparse-write}"
PROC_MOUNTS="${KAERU_PROC_MOUNTS:-/proc/mounts}"
STAGE_ROOT="${KAERU_STAGE_ROOT:-/data/local/kaeru}"
ROOT_PREFIX=""
DRY_RUN=0
USB_ROOT=""
FORCE_SLOT_SUFFIX=""

log() { echo "[kaeru-usb-linux] $*"; }
die() { echo "[kaeru-usb-linux] ERROR: $*" >&2; exit 1; }

_ksl_dir=$(dirname -- "$0")
for _ksl_cand in "$_ksl_dir/kaeru-shell-lib.sh" /system_ext/bin/kaeru-shell-lib.sh /system/bin/kaeru-shell-lib.sh; do
    if [ -f "$_ksl_cand" ] && [ ! -L "$_ksl_cand" ]; then
        # shellcheck disable=SC1090
        . "$_ksl_cand"
        break
    fi
done
command -v kaeru_refuse_symlink_tree >/dev/null 2>&1 || die "missing kaeru-shell-lib.sh"

# Minimal JSON extractors (no python3/jq required on Android).
json_str() {
    sed -n "s/.*\"$2\"[[:space:]]*:[[:space:]]*\"\([^\"]*\)\".*/\1/p" "$1" | head -n 1
}

json_num() {
    sed -n "s/.*\"$2\"[[:space:]]*:[[:space:]]*\([0-9][0-9]*\).*/\1/p" "$1" | head -n 1
}

valid_relpath() { kaeru_validate_safe_relpath "$1"; }
valid_sha256() { kaeru_validate_sha256 "$1"; }

refuse_symlink_tree() {
    kaeru_refuse_symlink_tree "$2" "$1" || die "refusing symlink: $2"
}

sha256_of() { kaeru_sha256_file "$1" || die "failed hashing $1"; }

is_linux_allowlisted() {
    case "$1" in
        boot|init_boot|vendor_boot|dtbo|pvmfw|vbmeta_system|vbmeta_vendor|vbmeta) return 0 ;;
        *) return 1 ;;
    esac
}

is_hard_refused() {
    case "$1" in
        persist|modem|fsg|efs|xbl|abl|userdata|metadata|super|firmware) return 0 ;;
        *) return 1 ;;
    esac
}

# Verify PUBLIC.txt (if present) does not report an unset login password.
check_public_txt() {
    _cpt_kit="$1"
    _cpt_pub="$_cpt_kit/linux/PUBLIC.txt"
    [ ! -L "$_cpt_pub" ] || die "refusing symlink: $_cpt_pub"
    [ -f "$_cpt_pub" ] || return 0
    if grep -Eiq '(password[[:space:]]*[:=][[:space:]]*\(?unset\)?|login[[:space:]]*password[[:space:]]*[:=][[:space:]]*(none|unset|empty|<unset>)|unset[[:space:]]+login[[:space:]]+password)' "$_cpt_pub"; then
        die "kit reports an unset Linux login password in PUBLIC.txt"
    fi
}

# Verify field kit manifest, SHA256SUMS, paths, allowlists, ordering, and file hashes fail-closed.
verify_kit() {
    _vk_dir="$1"
    [ ! -L "$_vk_dir" ] && [ -d "$_vk_dir" ] || die "invalid kit directory: $_vk_dir"
    _vk_man="$_vk_dir/manifest.json"
    _vk_sums="$_vk_dir/SHA256SUMS"
    refuse_symlink_tree "$_vk_dir" "$_vk_man"
    refuse_symlink_tree "$_vk_dir" "$_vk_sums"
    [ -f "$_vk_man" ] && [ -f "$_vk_sums" ] || die "missing manifest.json or SHA256SUMS in $_vk_dir"
    # What is written later is compared with this copy, not with what the drive says by then.
    SUMS_TEXT=$(cat "$_vk_sums") || die "cannot read $_vk_sums"

    _vk_fmt=$(json_str "$_vk_man" format)
    [ "$_vk_fmt" = "ryu-field-kit-v1" ] || die "unsupported kit format '${_vk_fmt:-none}'"

    _vk_layout=$(json_str "$_vk_man" layout)
    [ "$_vk_layout" = "ryu_linux" ] || die "kit does not contain a ryu_linux bundle (layout='${_vk_layout:-none}')"

    check_public_txt "$_vk_dir"

    # Parse SHA256SUMS strictly and check every listed file.
    _vk_count=0
    _vk_has_rootfs=0
    while IFS= read -r _vk_line || [ -n "$_vk_line" ]; do
        [ -n "$_vk_line" ] || continue
        _vk_hash=$(printf '%s\n' "$_vk_line" | awk '{print $1}' | tr 'A-F' 'a-f')
        _vk_rel=$(printf '%s\n' "$_vk_line" | sed -E 's/^[0-9a-fA-F]{64}[[:space:]][ *](\.\/)?//')
        valid_sha256 "$_vk_hash" || die "malformed SHA-256 in SHA256SUMS"
        valid_relpath "$_vk_rel" || die "unsafe path in SHA256SUMS: $_vk_rel"

        # Check allowlist/refusal rules for linux/*.img entries.
        # Note: SHA256SUMS may be sorted alphabetically (vbmeta before vendor_boot);
        # cmd_install enforces the strict flash order with vbmeta strictly LAST.
        case "$_vk_rel" in
            linux/*/*)
                die "unexpected file in kit SHA256SUMS: $_vk_rel"
                ;;
            linux/*.img)
                _vk_part=$(basename "$_vk_rel" .img)
                if is_hard_refused "$_vk_part"; then
                    die "hard-refused partition in kit: $_vk_part"
                fi
                is_linux_allowlisted "$_vk_part" || die "disallowed linux image in kit: $_vk_part"
                ;;
            linux/ryu_linux.simg|linux/ryu_linux.simg.part[0-9][0-9])
                _vk_has_rootfs=1
                ;;
            android/*)
                ;;
            *)
                die "unexpected file in kit SHA256SUMS: $_vk_rel"
                ;;
        esac

        _vk_fp="$_vk_dir/$_vk_rel"
        refuse_symlink_tree "$_vk_dir" "$_vk_fp"
        [ -f "$_vk_fp" ] || die "missing file in kit: $_vk_rel"
        _vk_got=$(sha256_of "$_vk_fp")
        [ "$_vk_got" = "$_vk_hash" ] || die "SHA-256 mismatch for $_vk_rel"
        _vk_count=$((_vk_count + 1))
    done < "$_vk_sums"

    [ "$_vk_count" -gt 0 ] || die "empty SHA256SUMS"
    [ "$_vk_has_rootfs" = 1 ] || die "kit missing linux/ryu_linux.simg (or .partXX)"

    # Also ensure manifest itself doesn't sneak in forbidden partition names.
    if grep -Eq '"partition"[[:space:]]*:[[:space:]]*"(persist|modem|fsg|efs|xbl|abl|userdata|metadata|super|firmware)"' "$_vk_man"; then
        die "manifest references a hard-refused partition"
    fi
    return 0
}

list_one_root() {
    _lr_r="$1"
    _lr_ko="$_lr_r/KaeruOS"
    [ -d "$_lr_ko" ] && [ ! -L "$_lr_ko" ] || return 0
    for _lr_k in "$_lr_ko"/field-kit*; do
        [ -d "$_lr_k" ] && [ ! -L "$_lr_k" ] || continue
        [ -f "$_lr_k/manifest.json" ] && [ -f "$_lr_k/SHA256SUMS" ] || continue
        _lr_lay=$(json_str "$_lr_k/manifest.json" layout)
        [ "$_lr_lay" = "ryu_linux" ] || continue
        _lr_kid=$(json_str "$_lr_k/manifest.json" kit_id)
        _lr_dis=$(json_str "$_lr_k/manifest.json" distro)
        [ -n "$_lr_kid" ] || _lr_kid=$(basename "$_lr_k")
        [ -n "$_lr_dis" ] || _lr_dis="linux"
        echo "KIT|$_lr_kid|$_lr_dis|$_lr_lay|$_lr_k"
    done
}

# SHA-256 that the checked SHA256SUMS lists for a file, or nothing.
sum_for() {
    printf '%s\n' "$SUMS_TEXT" | awk -v want="$1" \
        '{ f = substr($0, 67); sub(/^\.\//, "", f); if (f == want) { print tolower($1); exit } }'
}

cmd_list() {
    if [ -n "$USB_ROOT" ]; then
        list_one_root "$USB_ROOT"
        return 0
    fi
    for _cand in /mnt/media_rw/* /storage/*; do
        [ -d "$_cand" ] && [ ! -L "$_cand" ] || continue
        list_one_root "$_cand"
    done
}

# Resolve active Android slot suffix (_a or _b).
active_slot_suffix() {
    if [ -n "$FORCE_SLOT_SUFFIX" ]; then
        case "$FORCE_SLOT_SUFFIX" in
            _a|_b) echo "$FORCE_SLOT_SUFFIX"; return 0 ;;
            *) die "invalid --slot-suffix '$FORCE_SLOT_SUFFIX' (expected _a or _b)" ;;
        esac
    fi
    _s=$(getprop ro.boot.slot_suffix 2>/dev/null || echo "")
    case "$_s" in
        _a|_b) echo "$_s"; return 0 ;;
        *) die "cannot determine active Android slot suffix (got '${_s:-empty}')" ;;
    esac
}

# Verify by-name symlink resolves strictly to a real node matching partition name (454993c rule).
resolve_partition_node() {
    _rpn_name="$1"
    if is_hard_refused "$_rpn_name"; then
        die "refusing hard-refused partition: $_rpn_name"
    fi
    _rpn_link="$ROOT_PREFIX/dev/block/by-name/$_rpn_name"
    [ -e "$_rpn_link" ] || die "partition not found: $_rpn_link"
    _rpn_real=$(readlink -f "$_rpn_link") || die "cannot resolve $_rpn_link"
    # In real mode require block device; in --root test mode also accept regular fake partition files.
    if [ -n "$ROOT_PREFIX" ]; then
        [ -b "$_rpn_real" ] || [ -f "$_rpn_real" ] || die "invalid target node for $_rpn_name: $_rpn_real"
        case "$_rpn_real" in
            "$ROOT_PREFIX"/*) ;;
            *) die "by-name link for $_rpn_name escaped fake root: $_rpn_real" ;;
        esac
    else
        [ -b "$_rpn_real" ] || die "target for $_rpn_name is not a block device: $_rpn_real"
    fi
    # Confirm sysfs partition name matches when available (or basename matches in fake root).
    _rpn_devbase=$(basename "$_rpn_real")
    _rpn_uevent="/sys/class/block/$_rpn_devbase/uevent"
    if [ -z "$ROOT_PREFIX" ]; then
        _rpn_pn=$(sed -n 's/^PARTNAME=//p' "$_rpn_uevent" 2>/dev/null | head -n 1)
        [ "$_rpn_pn" = "$_rpn_name" ] || die "by-name $_rpn_name points to partition '${_rpn_pn:-unknown}'"
    else
        case "$_rpn_devbase" in
            *"$_rpn_name"*) ;;
            *) die "fake by-name $_rpn_name points to unexpected node '$_rpn_devbase'" ;;
        esac
    fi
    echo "$_rpn_real"
}

# Prints android, linux, empty or unknown: the same test as ota-guard and Ryu Recovery (slots.cpp).
slot_kind() {
    _sk_node=$(resolve_partition_node "boot$1") || return 1
    _sk_hex=$(head -c 4096 "$_sk_node" 2>/dev/null | od -An -v -tx1 | tr -d ' \n')
    if [ "${#_sk_hex}" -ne 8192 ]; then echo unknown; return 0; fi
    case "$_sk_hex" in
        *[!0]*) ;;
        *) echo empty; return 0 ;;
    esac
    boot_kind "$_sk_node"
}

# Prints android, linux or unknown for the boot image in a file or partition.
boot_kind() {
    _bk_text=$(head -c 4096 "$1" 2>/dev/null | tr '\000' '\n' | tr -cd '\n -~')
    case "$_bk_text" in
        ANDROID!*) ;;
        *) echo unknown; return 0 ;;
    esac
    if printf '%s\n' "$_bk_text" | grep -Eq 'pmos_(boot|root)|(^| )root=|plymouth|systemd\.'; then
        echo linux
    else
        echo android
    fi
}

# Rollback index of a vbmeta image or partition as 16 hex digits, or nothing.
rollback_hex() {
    [ "$(head -c 4 "$1" 2>/dev/null)" = AVB0 ] || return 0
    od -An -v -tx1 -j 112 -N 8 "$1" 2>/dev/null | tr -d ' \n'
}

check_not_mounted() {
    [ -r "$PROC_MOUNTS" ] || die "cannot read $PROC_MOUNTS, so ryu_linux may be mounted"
    if grep -Eq '(ryu-shared|ryu_shared|ryu_linux)' "$PROC_MOUNTS"; then
        die "ryu_linux or ryu_shared is currently mounted; lock/unmount it before installing"
    fi
}

# Copies a boot image off the drive and checks the copy; only the copy is written later.
stage_image() {
    _si_rel="$1"
    _si_dst="$2"
    _si_want=$(sum_for "$_si_rel")
    valid_sha256 "$_si_want" || die "SHA256SUMS does not list $_si_rel"
    cat "$_kit/$_si_rel" > "$_si_dst" || die "cannot copy $_si_rel to $STAGE"
    [ "$(sha256_of "$_si_dst")" = "$_si_want" ] || die "the USB drive returned different data than before: $_si_rel"
}

node_size() {
    if [ -b "$1" ]; then blockdev --getsize64 "$1" 2>/dev/null; else stat -c %s "$1" 2>/dev/null; fi
}

check_fits() {
    _cf_sz=$(stat -c %s "$1" 2>/dev/null)
    _cf_dsz=$(node_size "$2")
    [ "${_cf_sz:-0}" -gt 0 ] || die "empty image for $3"
    [ "${_cf_dsz:-0}" -gt 0 ] || die "cannot read the size of $3"
    [ "$_cf_sz" -le "$_cf_dsz" ] || die "image for $3 ($_cf_sz B) exceeds target size ($_cf_dsz B)"
}

flash_raw_image_verified() {
    _fri_src="$1"
    _fri_dst="$2"
    _fri_label="$3"
    _fri_want=$(sha256_of "$_fri_src")
    _fri_sz=$(stat -c %s "$_fri_src" 2>/dev/null || echo 0)
    dd if="$_fri_src" of="$_fri_dst" bs=1048576 conv=notrunc,fsync 2>/dev/null \
        || die "failed writing $_fri_label to $_fri_dst"
    # Read it back from the storage, not from memory.
    [ ! -b "$_fri_dst" ] || blockdev --flushbufs "$_fri_dst" || die "cannot flush $_fri_label"
    _fri_got=$(head -c "$_fri_sz" "$_fri_dst" | sha256sum | awk '{print $1}')
    [ "$_fri_got" = "$_fri_want" ] || die "read-back SHA-256 mismatch on $_fri_label"
    log "VERIFIED $_fri_label (${_fri_sz} B)"
}

cmd_install() {
    _kit="$1"
    verify_kit "$_kit"
    log "Kit verified: $_kit"

    _active=$(active_slot_suffix)
    if [ "$_active" = "_a" ]; then
        _target="_b"
    else
        _target="_a"
    fi
    [ "$_target" != "$_active" ] || die "refusing to overwrite active Android slot $_active"
    log "Active Android slot: $_active (untouched); target Linux slot: $_target"

    # The other slot may hold a second Android (an update that waits for a restart).
    _kind=$(slot_kind "$_target") || exit 1
    case "$_kind" in
        linux|empty) ;;
        android) die "slot $_target holds Android, not Linux; refusing to overwrite it" ;;
        *) die "slot $_target cannot be read; refusing to overwrite it" ;;
    esac

    check_not_mounted

    _ryu_linux_node=$(resolve_partition_node "ryu_linux") || exit 1
    log "Target ryu_linux node: $_ryu_linux_node"

    # Gather sparse rootfs parts in strict order without word-splitting paths containing spaces.
    if [ -f "$_kit/linux/ryu_linux.simg" ]; then
        set -- "$_kit/linux/ryu_linux.simg"
    else
        set --
        for _p in "$_kit"/linux/ryu_linux.simg.part[0-9][0-9]; do
            [ -f "$_p" ] && set -- "$@" "$_p"
        done
    fi
    # Only files that were checked, each with its SHA-256.
    for _p in "$@"; do
        shift
        _psum=$(sum_for "linux/${_p##*/}")
        valid_sha256 "$_psum" || die "SHA256SUMS does not list linux/${_p##*/}"
        set -- "$@" --sha256 "$_psum" "$_p"
    done
    [ "$#" -gt 0 ] || die "no sparse rootfs files found in $_kit/linux"

    # Gather allowlisted boot images strictly in order, vbmeta LAST.
    _boot_order="boot init_boot vendor_boot dtbo pvmfw vbmeta_system vbmeta_vendor vbmeta"
    _to_flash=""
    for _bp in $_boot_order; do
        if [ -f "$_kit/linux/${_bp}.img" ]; then
            _bnode=$(resolve_partition_node "${_bp}${_target}") || exit 1
            valid_sha256 "$(sum_for "linux/${_bp}.img")" || die "SHA256SUMS does not list linux/${_bp}.img"
            check_fits "$_kit/linux/${_bp}.img" "$_bnode" "${_bp}${_target}"
            log "Will flash ${_bp}${_target} -> $_bnode"
            _to_flash="${_to_flash:+$_to_flash }$_bp"
        fi
    done
    [ -n "$_to_flash" ] || die "kit has no allowlisted Linux boot images"
    if [ -f "$_kit/linux/boot.img" ] && [ "$(boot_kind "$_kit/linux/boot.img")" != linux ]; then
        die "linux/boot.img is not a Linux boot image"
    fi
    # On a locked bootloader the higher index would lock the other slot out for good.
    _state=$(getprop ro.boot.verifiedbootstate 2>/dev/null)
    if [ "$_state" != orange ] && [ -f "$_kit/linux/vbmeta.img" ]; then
        _rb_node=$(resolve_partition_node "vbmeta$_active") || exit 1
        _rb_kit=$(rollback_hex "$_kit/linux/vbmeta.img")
        _rb_have=$(rollback_hex "$_rb_node")
        [ -n "$_rb_kit" ] && [ "$_rb_kit" = "$_rb_have" ] ||
            die "locked bootloader: rollback index of the kit (${_rb_kit:-none}) and of Android (${_rb_have:-none}) differ"
        log "WARNING: locked bootloader: Linux starts only if this kit is signed with the key of this phone"
    fi

    if [ "$DRY_RUN" = 1 ]; then
        echo "DRY_RUN=OK active=$_active target=$_target ryu_linux=$_ryu_linux_node images=$_to_flash"
        return 0
    fi

    [ -x "$SPARSE_WRITER" ] || die "sparse writer not found/executable at $SPARSE_WRITER"

    # All boot images are copied and checked before the first write, so a pulled drive or a bad
    # copy cannot leave the slot with half of them.
    mkdir -p "$STAGE_ROOT" || die "cannot create $STAGE_ROOT"
    STAGE=$(mktemp -d "$STAGE_ROOT/.usb-linux.XXXXXX") || die "cannot create a folder in $STAGE_ROOT"
    trap 'rm -rf "$STAGE"' EXIT
    trap 'exit 1' HUP INT TERM
    for _bp in $_to_flash; do
        stage_image "linux/${_bp}.img" "$STAGE/${_bp}.img"
    done

    log "Streaming sparse rootfs to ryu_linux..."
    "$SPARSE_WRITER" "$_ryu_linux_node" "$@" || die "ryu-sparse-write failed on ryu_linux"

    for _bp in $_to_flash; do
        _bnode=$(resolve_partition_node "${_bp}${_target}") || exit 1
        flash_raw_image_verified "$STAGE/${_bp}.img" "$_bnode" "${_bp}${_target}"
    done

    echo "INSTALL_OK active=$_active target=$_target images=$_to_flash"
}

MODE=""
ARG_DIR=""
while [ $# -gt 0 ]; do
    case "$1" in
        --list) MODE="list"; shift ;;
        --verify) [ $# -ge 2 ] || die "--verify requires <kit_dir>"; MODE="verify"; ARG_DIR="$2"; shift 2 ;;
        --install) [ $# -ge 2 ] || die "--install requires <kit_dir>"; MODE="install"; ARG_DIR="$2"; shift 2 ;;
        --dry-run) DRY_RUN=1; shift ;;
        --usb-root) [ $# -ge 2 ] || die "--usb-root requires <dir>"; USB_ROOT="$2"; shift 2 ;;
        --root) [ $# -ge 2 ] || die "--root requires <dir>"; ROOT_PREFIX="$2"; shift 2 ;;
        --slot-suffix) [ $# -ge 2 ] || die "--slot-suffix requires _a or _b"; FORCE_SLOT_SUFFIX="$2"; shift 2 ;;
        *) die "usage: kaeru-usb-linux <--list [--usb-root <dir>] | --verify <kit_dir> | --install <kit_dir> [--dry-run] [--root <dir>] [--slot-suffix <_a|_b>]>" ;;
    esac
done

# Only for the tests: on the phone the running slot is never a matter of opinion.
[ -z "$FORCE_SLOT_SUFFIX" ] || [ -n "$ROOT_PREFIX" ] || die "--slot-suffix needs --root"

case "$MODE" in
    list)    cmd_list ;;
    verify)  verify_kit "$ARG_DIR"; echo "VERIFY_OK dir=$ARG_DIR" ;;
    install) cmd_install "$ARG_DIR" ;;
    *) die "usage: kaeru-usb-linux <--list | --verify <kit_dir> | --install <kit_dir> [--dry-run]>" ;;
esac
