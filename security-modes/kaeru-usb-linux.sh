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
ROOT_PREFIX=""
DRY_RUN=0
USB_ROOT=""
FORCE_SLOT_SUFFIX=""

log() { echo "[kaeru-usb-linux] $*"; }
die() { echo "[kaeru-usb-linux] ERROR: $*" >&2; exit 1; }

# Minimal JSON extractors (no python3/jq required on Android).
json_str() {
    sed -n "s/.*\"$2\"[[:space:]]*:[[:space:]]*\"\([^\"]*\)\".*/\1/p" "$1" | head -n 1
}

json_num() {
    sed -n "s/.*\"$2\"[[:space:]]*:[[:space:]]*\([0-9][0-9]*\).*/\1/p" "$1" | head -n 1
}

valid_relpath() {
    case "${1:-}" in
        ""|/*|*\\*|..|../*|*/..|*/../*|./*|*/./*|*//*) return 1 ;;
    esac
    return 0
}

valid_sha256() {
    case "${1:-}" in
        *[!0-9a-f]*) return 1 ;;
    esac
    [ "${#1}" -eq 64 ]
}

refuse_symlink_tree() {
    _rst_base="$1"
    _rst_target="$2"
    [ ! -L "$_rst_base" ] || die "refusing symlink directory: $_rst_base"
    _rst_cur="$_rst_target"
    while [ "$_rst_cur" != "$_rst_base" ] && [ "$_rst_cur" != "/" ] && [ "$_rst_cur" != "." ]; do
        [ ! -L "$_rst_cur" ] || die "refusing symlink: $_rst_cur"
        _rst_next=$(dirname "$_rst_cur")
        [ "$_rst_next" != "$_rst_cur" ] || break
        _rst_cur="$_rst_next"
    done
    [ ! -L "$_rst_target" ] || die "refusing symlink: $_rst_target"
}

sha256_of() {
    sha256sum "$1" | awk '{print $1}'
}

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

    _vk_fmt=$(json_str "$_vk_man" format)
    [ "$_vk_fmt" = "ryu-field-kit-v1" ] || die "unsupported kit format '${_vk_fmt:-none}'"

    _vk_layout=$(json_str "$_vk_man" layout)
    [ "$_vk_layout" = "ryu_linux" ] || die "kit does not contain a ryu_linux bundle (layout='${_vk_layout:-none}')"

    check_public_txt "$_vk_dir"

    # Parse SHA256SUMS strictly and check every listed file.
    _vk_count=0
    _vk_seen_vbmeta=0
    _vk_has_rootfs=0
    while IFS= read -r _vk_line || [ -n "$_vk_line" ]; do
        [ -n "$_vk_line" ] || continue
        _vk_hash=$(printf '%s\n' "$_vk_line" | awk '{print $1}' | tr 'A-F' 'a-f')
        _vk_rel=$(printf '%s\n' "$_vk_line" | sed -E 's/^[0-9a-fA-F]{64}[[:space:]][ *](\.\/)?//')
        valid_sha256 "$_vk_hash" || die "malformed SHA-256 in SHA256SUMS"
        valid_relpath "$_vk_rel" || die "unsafe path in SHA256SUMS: $_vk_rel"

        # Check allowlist/refusal rules for linux/*.img entries.
        case "$_vk_rel" in
            linux/*.img)
                _vk_part=$(basename "$_vk_rel" .img)
                if is_hard_refused "$_vk_part"; then
                    die "hard-refused partition in kit: $_vk_part"
                fi
                is_linux_allowlisted "$_vk_part" || die "disallowed linux image in kit: $_vk_part"
                if [ "$_vk_part" = "vbmeta" ]; then
                    _vk_seen_vbmeta=1
                elif [ "$_vk_seen_vbmeta" = 1 ]; then
                    die "vbmeta.img must be listed after $_vk_part"
                fi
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

cmd_list() {
    _roots=""
    if [ -n "$USB_ROOT" ]; then
        _roots="$USB_ROOT"
    else
        for _cand in /mnt/media_rw/* /storage/*; do
            [ -d "$_cand" ] && [ ! -L "$_cand" ] && _roots="${_roots:+$_roots }$_cand"
        done
    fi
    for _r in $_roots; do
        _ko="$_r/KaeruOS"
        [ -d "$_ko" ] && [ ! -L "$_ko" ] || continue
        for _k in "$_ko"/field-kit*; do
            [ -d "$_k" ] && [ ! -L "$_k" ] || continue
            [ -f "$_k/manifest.json" ] && [ -f "$_k/SHA256SUMS" ] || continue
            _lay=$(json_str "$_k/manifest.json" layout)
            [ "$_lay" = "ryu_linux" ] || continue
            _kid=$(json_str "$_k/manifest.json" kit_id)
            _dis=$(json_str "$_k/manifest.json" distro)
            [ -n "$_kid" ] || _kid=$(basename "$_k")
            [ -n "$_dis" ] || _dis="linux"
            echo "KIT|$_kid|$_dis|$_lay|$_k"
        done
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
    if [ -z "$ROOT_PREFIX" ] && [ -r "$_rpn_uevent" ]; then
        _rpn_pn=$(sed -n 's/^PARTNAME=//p' "$_rpn_uevent" | head -n 1)
        [ -z "$_rpn_pn" ] || [ "$_rpn_pn" = "$_rpn_name" ] || die "by-name $_rpn_name points to partition '$_rpn_pn'"
    elif [ -n "$ROOT_PREFIX" ]; then
        case "$_rpn_devbase" in
            *"$_rpn_name"*) ;;
            *) die "fake by-name $_rpn_name points to unexpected node '$_rpn_devbase'" ;;
        esac
    fi
    echo "$_rpn_real"
}

check_not_mounted() {
    [ -r "$PROC_MOUNTS" ] || return 0
    if grep -Eq '(ryu-shared|ryu_shared|ryu_linux)' "$PROC_MOUNTS"; then
        die "ryu_linux or ryu_shared is currently mounted; lock/unmount it before installing"
    fi
}

flash_raw_image_verified() {
    _fri_src="$1"
    _fri_dst="$2"
    _fri_label="$3"
    _fri_want=$(sha256_of "$_fri_src")
    _fri_sz=$(stat -c %s "$_fri_src" 2>/dev/null || echo 0)
    [ "$_fri_sz" -gt 0 ] || die "empty image: $_fri_src"
    if [ -f "$_fri_dst" ] || [ -b "$_fri_dst" ]; then
        _fri_dsz=$(stat -c %s "$_fri_dst" 2>/dev/null || echo 0)
        if [ -f "$_fri_dst" ] && [ "$_fri_sz" -gt "$_fri_dsz" ]; then
            die "image $_fri_label (${_fri_sz} B) exceeds target size ($_fri_dsz B)"
        fi
    fi
    dd if="$_fri_src" of="$_fri_dst" bs=1048576 conv=notrunc,fsync 2>/dev/null \
        || die "failed writing $_fri_label to $_fri_dst"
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

    check_not_mounted

    _ryu_linux_node=$(resolve_partition_node "ryu_linux") || exit 1
    log "Target ryu_linux node: $_ryu_linux_node"

    # Gather sparse rootfs parts in strict order.
    _parts=""
    if [ -f "$_kit/linux/ryu_linux.simg" ]; then
        _parts="$_kit/linux/ryu_linux.simg"
    else
        for _p in "$_kit"/linux/ryu_linux.simg.part[0-9][0-9]; do
            [ -f "$_p" ] && _parts="${_parts:+$_parts }$_p"
        done
    fi
    [ -n "$_parts" ] || die "no sparse rootfs files found in $_kit/linux"

    # Gather allowlisted boot images strictly in order, vbmeta LAST.
    _boot_order="boot init_boot vendor_boot dtbo pvmfw vbmeta_system vbmeta_vendor vbmeta"
    _to_flash=""
    for _bp in $_boot_order; do
        if [ -f "$_kit/linux/${_bp}.img" ]; then
            _bnode=$(resolve_partition_node "${_bp}${_target}") || exit 1
            log "Will flash ${_bp}${_target} -> $_bnode"
            _to_flash="${_to_flash:+$_to_flash }$_bp"
        fi
    done
    [ -n "$_to_flash" ] || die "kit has no allowlisted Linux boot images"

    if [ "$DRY_RUN" = 1 ]; then
        echo "DRY_RUN=OK active=$_active target=$_target ryu_linux=$_ryu_linux_node images=$_to_flash"
        return 0
    fi

    [ -x "$SPARSE_WRITER" ] || die "sparse writer not found/executable at $SPARSE_WRITER"
    log "Streaming sparse rootfs to ryu_linux..."
    # shellcheck disable=SC2086
    "$SPARSE_WRITER" "$_ryu_linux_node" $_parts || die "ryu-sparse-write failed on ryu_linux"

    for _bp in $_to_flash; do
        _bnode=$(resolve_partition_node "${_bp}${_target}") || exit 1
        flash_raw_image_verified "$_kit/linux/${_bp}.img" "$_bnode" "${_bp}${_target}"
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

case "$MODE" in
    list)    cmd_list ;;
    verify)  verify_kit "$ARG_DIR"; echo "VERIFY_OK dir=$ARG_DIR" ;;
    install) cmd_install "$ARG_DIR" ;;
    *) die "usage: kaeru-usb-linux <--list | --verify <kit_dir> | --install <kit_dir> [--dry-run]>" ;;
esac
