#!/system/bin/sh
# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: GPL-3.0-only
# Offline USB Vault Backup & Restore helper (/system_ext/bin/kaeru-usb-backup).
# Strictly POSIX sh/mksh + sha256sum (NO openssl, NO python3, NO secrets in argv).
# Copies encrypted vault snapshots verbatim — NEVER decrypts or logs vault contents.
#
# Usage:
#   kaeru-usb-backup --export --src <ryu_shared_backups> --usb <usb_root> [--label <name>]
#   kaeru-usb-backup --list [--usb-root <dir>]
#   kaeru-usb-backup --verify <bundle_dir>
#   kaeru-usb-backup --restore <bundle_dir> --dst <ryu_shared_backups> [--dry-run] [--force]

PATH="/system_ext/bin:/system/bin:/vendor/bin:${PATH:-/system/bin}"
export PATH

ALLOW_APPS="kaeru-pass kaeru-notes kaeru-osint kaeru-camera kaeru-recon kaeru-sdr vault"
FORMAT="ryu-usb-vault-backup-v1"

log() { echo "[kaeru-usb-backup] $*"; }
die() { echo "[kaeru-usb-backup] ERROR: $*" >&2; exit 1; }

_ksl_dir=$(dirname -- "$0")
for _ksl_cand in "$_ksl_dir/kaeru-shell-lib.sh" /system_ext/bin/kaeru-shell-lib.sh /system/bin/kaeru-shell-lib.sh; do
    if [ -f "$_ksl_cand" ] && [ ! -L "$_ksl_cand" ]; then
        # shellcheck disable=SC1090
        . "$_ksl_cand"
        break
    fi
done
command -v kaeru_refuse_symlink_tree >/dev/null 2>&1 || die "missing kaeru-shell-lib.sh"

valid_app() {
    case "${1:-}" in
        kaeru-pass|kaeru-notes|kaeru-osint|kaeru-camera|kaeru-recon|kaeru-sdr|vault) return 0 ;;
        *) return 1 ;;
    esac
}

valid_label() { kaeru_validate_safe_label "$1"; }

valid_snap_file() {
    case "${1:-}" in
        ""|.*|*..*|*/*|*[!A-Za-z0-9._-]*) return 1 ;;
        *.bak|*.manifest.json) return 0 ;;
        *) return 1 ;;
    esac
}

valid_relpath() { kaeru_validate_safe_relpath "$1"; }
valid_sha256() { kaeru_validate_sha256 "$1"; }

json_str() {
    sed -n "s/.*\"$2\"[[:space:]]*:[[:space:]]*\"\([^\"]*\)\".*/\1/p" "$1" | head -n 1
}

json_num() {
    sed -n "s/.*\"$2\"[[:space:]]*:[[:space:]]*\([0-9][0-9]*\).*/\1/p" "$1" | head -n 1
}

refuse_symlink_and_hardlink() {
    _rsh_path="$1"
    [ ! -L "$_rsh_path" ] || die "refusing symlink: $_rsh_path"
    [ -f "$_rsh_path" ] || die "not a regular file: $_rsh_path"
    _rsh_links=$(stat -c '%h' "$_rsh_path" 2>/dev/null || echo 0)
    [ "$_rsh_links" = "1" ] || die "refusing hardlinked file ($_rsh_links links): $_rsh_path"
}

refuse_symlink_ancestors() {
    kaeru_refuse_symlink_tree "$2" "$1" || die "refusing symlink: $2"
}

sha256_of() { kaeru_sha256_file "$1" || die "failed hashing $1"; }

# $3: what the copy must hash to. It is checked before the copy takes the place of an existing file.
copy_atomic_0600() {
    _ca_src="$1"
    _ca_dst="$2"
    _ca_want="$3"
    _ca_dir=$(dirname "$_ca_dst")
    [ ! -L "$_ca_dir" ] || die "refusing symlink dir: $_ca_dir"
    [ ! -L "$_ca_dst" ] || die "refusing symlink destination: $_ca_dst"
    _ca_tmp=$(mktemp "$_ca_dir/.bk.XXXXXX") || die "cannot create temp file in $_ca_dir"
    if ! chmod 0600 "$_ca_tmp" || ! cat "$_ca_src" > "$_ca_tmp" ||
        [ "$(sha256_of "$_ca_tmp")" != "$_ca_want" ] || ! mv -f "$_ca_tmp" "$_ca_dst"; then
        rm -f "$_ca_tmp"
        die "failed writing $_ca_dst"
    fi
}

# Sets _cr_hash, _cr_rel and _cr_target from a SHA256SUMS line. Every read of the bundle goes through
# here: a drive may return something else than when verify_bundle looked at it.
restore_target() {
    _cr_hash=$(printf '%s\n' "$1" | awk '{print $1}' | tr 'A-F' 'a-f')
    _cr_rel=$(printf '%s\n' "$1" | sed -E 's/^[0-9a-fA-F]{64}[[:space:]][ *](\.\/)?//')
    _cr_app="${_cr_rel%%/*}"
    _cr_target="$_dst/$_cr_rel"
    valid_sha256 "$_cr_hash" || die "malformed SHA-256 in SHA256SUMS"
    valid_relpath "$_cr_rel" && valid_app "$_cr_app" && valid_snap_file "${_cr_rel#*/}" ||
        die "unsafe path in SHA256SUMS: $_cr_rel"
    [ ! -L "$_dst/$_cr_app" ] || die "refusing symlink app dir: $_dst/$_cr_app"
    [ ! -L "$_cr_target" ] || die "refusing symlink destination file: $_cr_target"
    if [ -e "$_cr_target" ] && [ "$_force" != 1 ]; then
        die "destination file already exists: $_cr_rel (pass --force to overwrite)"
    fi
}

cmd_export() {
    _src="$1"
    _usb="$2"
    _label="$3"
    [ -n "$_src" ] && [ -n "$_usb" ] || die "usage: kaeru-usb-backup --export --src <backups_dir> --usb <usb_root> [--label <name>]"
    if [ -z "$_label" ]; then
        _label="backup-$(date -u +%Y%m%dT%H%M%SZ)"
    fi
    valid_label "$_label" || die "invalid backup label '$_label'"
    [ ! -L "$_src" ] && [ -d "$_src" ] || die "invalid source backups directory: $_src"
    [ ! -L "$_usb" ] && [ -d "$_usb" ] || die "invalid USB root directory: $_usb"

    _base="$_usb/KaeruOS/vault-backups"
    [ ! -L "$_usb/KaeruOS" ] || die "refusing symlink: $_usb/KaeruOS"
    [ ! -L "$_base" ] || die "refusing symlink: $_base"
    _out="$_base/$_label"
    [ ! -e "$_out" ] && [ ! -L "$_out" ] || die "bundle already exists: $_out"

    mkdir -p "$_base" && mkdir "$_out" || die "cannot create $_out"
    # This folder is new, so an export that fails (a full drive) takes its unfinished bundle with it.
    trap 'rm -rf "$_out"' EXIT
    trap 'exit 1' HUP INT TERM
    chmod 0700 "$_out" 2>/dev/null || true

    _sums_tmp=$(mktemp "$_out/.sums.XXXXXX") || die "cannot create temp SHA256SUMS"
    chmod 0600 "$_sums_tmp"

    _file_count=0
    _snap_count=0

    for _app in $ALLOW_APPS; do
        _adir="$_src/$_app"
        [ ! -L "$_adir" ] || die "refusing symlink app dir: $_adir"
        [ -d "$_adir" ] || continue

        _app_out="$_out/$_app"
        _made_app=0
        for _fp in "$_adir"/*.bak "$_adir"/*.manifest.json; do
            [ -e "$_fp" ] || [ -L "$_fp" ] || continue
            _bn=$(basename "$_fp")
            valid_snap_file "$_bn" || die "unsafe snapshot filename: $_bn"
            refuse_symlink_and_hardlink "$_fp"
            if [ "$_made_app" = 0 ]; then
                mkdir -p "$_app_out" || die "cannot create $_app_out"
                chmod 0700 "$_app_out" 2>/dev/null || true
                _made_app=1
            fi
            _dst_fp="$_app_out/$_bn"
            _sha=$(sha256_of "$_fp")
            valid_sha256 "$_sha" || die "invalid sha256 computed for $_app/$_bn"
            copy_atomic_0600 "$_fp" "$_dst_fp" "$_sha"
            printf '%s  %s/%s\n' "$_sha" "$_app" "$_bn" >> "$_sums_tmp" || die "cannot write SHA256SUMS"
            _file_count=$((_file_count + 1))
            case "$_bn" in
                *.manifest.json) _snap_count=$((_snap_count + 1)) ;;
            esac
        done
    done

    if [ "$_file_count" -eq 0 ] || [ "$_snap_count" -eq 0 ]; then
        die "no encrypted snapshots found to export in $_src"
    fi

    _created=$(date -u +%Y-%m-%dT%H:%M:%SZ)
    _man_tmp=$(mktemp "$_out/.man.XXXXXX") || die "cannot create temp bundle-manifest.json"
    chmod 0600 "$_man_tmp"
    printf '{"created_utc":"%s","file_count":%s,"format":"%s","label":"%s","snapshot_count":%s}\n' \
        "$_created" "$_file_count" "$FORMAT" "$_label" "$_snap_count" > "$_man_tmp" || die "cannot write bundle-manifest.json"
    mv -f "$_sums_tmp" "$_out/SHA256SUMS" || die "failed saving SHA256SUMS"
    chmod 0600 "$_out/SHA256SUMS"
    mv -f "$_man_tmp" "$_out/bundle-manifest.json" || die "failed saving bundle-manifest.json"
    chmod 0600 "$_out/bundle-manifest.json"
    sync   # "saved" must be true when the drive is pulled out right after it
    trap - EXIT HUP INT TERM
    echo "EXPORT_OK label=$_label snapshots=$_snap_count files=$_file_count dir=$_out"
}

list_one_root() {
    _lr_root="$1"
    _lr_vb="$_lr_root/KaeruOS/vault-backups"
    [ -d "$_lr_vb" ] && [ ! -L "$_lr_vb" ] || return 0
    for _lr_b in "$_lr_vb"/*; do
        [ -d "$_lr_b" ] && [ ! -L "$_lr_b" ] || continue
        _lr_m="$_lr_b/bundle-manifest.json"
        _lr_s="$_lr_b/SHA256SUMS"
        [ -f "$_lr_m" ] && [ ! -L "$_lr_m" ] && [ -f "$_lr_s" ] && [ ! -L "$_lr_s" ] || continue
        _lr_fmt=$(json_str "$_lr_m" format)
        [ "$_lr_fmt" = "$FORMAT" ] || continue
        _lr_lbl=$(json_str "$_lr_m" label)
        _lr_cnt=$(json_num "$_lr_m" snapshot_count)
        _lr_cat=$(json_str "$_lr_m" created_utc)
        [ -n "$_lr_lbl" ] || _lr_lbl=$(basename "$_lr_b")
        [ -n "$_lr_cnt" ] || _lr_cnt="0"
        [ -n "$_lr_cat" ] || _lr_cat="unknown"
        echo "BACKUP|$_lr_lbl|$_lr_cnt|$_lr_cat|$_lr_b"
    done
}

cmd_list() {
    _usb_root="$1"
    if [ -n "$_usb_root" ]; then
        list_one_root "$_usb_root"
        return 0
    fi
    for _cand in /mnt/media_rw/* /storage/*; do
        [ -d "$_cand" ] && [ ! -L "$_cand" ] || continue
        list_one_root "$_cand"
    done
}

verify_bundle() {
    _vb_dir="$1"
    [ -n "$_vb_dir" ] || die "missing bundle directory"
    [ ! -L "$_vb_dir" ] && [ -d "$_vb_dir" ] || die "invalid bundle directory: $_vb_dir"
    _vb_man="$_vb_dir/bundle-manifest.json"
    _vb_sums="$_vb_dir/SHA256SUMS"
    refuse_symlink_ancestors "$_vb_dir" "$_vb_man"
    refuse_symlink_ancestors "$_vb_dir" "$_vb_sums"
    [ -f "$_vb_man" ] && [ -f "$_vb_sums" ] || die "missing bundle-manifest.json or SHA256SUMS in $_vb_dir"
    refuse_symlink_and_hardlink "$_vb_man"
    refuse_symlink_and_hardlink "$_vb_sums"

    _vb_fmt=$(json_str "$_vb_man" format)
    [ "$_vb_fmt" = "$FORMAT" ] || die "unsupported bundle format '${_vb_fmt:-none}'"

    _vb_count=0
    while IFS= read -r _vb_line || [ -n "$_vb_line" ]; do
        [ -n "$_vb_line" ] || continue
        _vb_hash=$(printf '%s\n' "$_vb_line" | awk '{print $1}' | tr 'A-F' 'a-f')
        _vb_rel=$(printf '%s\n' "$_vb_line" | sed -E 's/^[0-9a-fA-F]{64}[[:space:]][ *](\.\/)?//')
        valid_sha256 "$_vb_hash" || die "malformed SHA-256 in SHA256SUMS"
        valid_relpath "$_vb_rel" || die "unsafe path in SHA256SUMS: $_vb_rel"
        _vb_app="${_vb_rel%%/*}"
        _vb_bn="${_vb_rel#*/}"
        valid_app "$_vb_app" || die "disallowed app in bundle: $_vb_app"
        valid_snap_file "$_vb_bn" || die "unsafe snapshot filename in bundle: $_vb_bn"
        _vb_fp="$_vb_dir/$_vb_rel"
        refuse_symlink_ancestors "$_vb_dir" "$_vb_fp"
        refuse_symlink_and_hardlink "$_vb_fp"
        _vb_got=$(sha256_of "$_vb_fp")
        [ "$_vb_got" = "$_vb_hash" ] || die "SHA-256 mismatch for $_vb_rel"
        _vb_count=$((_vb_count + 1))
    done < "$_vb_sums"

    [ "$_vb_count" -gt 0 ] || die "bundle SHA256SUMS is empty"
    return 0
}

cmd_restore() {
    _bdir="$1"
    _dst="$2"
    _dry="$3"
    _force="$4"
    [ -n "$_bdir" ] && [ -n "$_dst" ] || die "usage: kaeru-usb-backup --restore <bundle_dir> --dst <backups_dir> [--dry-run] [--force]"
    verify_bundle "$_bdir"
    [ ! -L "$_dst" ] || die "refusing symlink destination root: $_dst"
    mkdir -p "$_dst" || die "cannot create destination directory: $_dst"
    chmod 0700 "$_dst" 2>/dev/null || true

    # Pre-check collisions before restoring any file.
    _planned=0
    while IFS= read -r _cr_line || [ -n "$_cr_line" ]; do
        [ -n "$_cr_line" ] || continue
        restore_target "$_cr_line"
        _planned=$((_planned + 1))
    done < "$_bdir/SHA256SUMS"

    if [ "$_dry" = 1 ]; then
        echo "DRY_RUN=OK files=$_planned dst=$_dst"
        return 0
    fi

    _restored=0
    while IFS= read -r _cr_line || [ -n "$_cr_line" ]; do
        [ -n "$_cr_line" ] || continue
        restore_target "$_cr_line"
        mkdir -p "$_dst/$_cr_app" || die "cannot create $_dst/$_cr_app"
        chmod 0700 "$_dst/$_cr_app" 2>/dev/null || true
        copy_atomic_0600 "$_bdir/$_cr_rel" "$_cr_target" "$_cr_hash"
        _restored=$((_restored + 1))
    done < "$_bdir/SHA256SUMS"

    echo "RESTORE_OK files=$_restored dst=$_dst"
}

MODE=""
SRC=""
DST=""
USB=""
LABEL=""
BUNDLE=""
DRY_RUN=0
FORCE=0

while [ $# -gt 0 ]; do
    case "$1" in
        --export) MODE="export"; shift ;;
        --list) MODE="list"; shift ;;
        --verify) [ $# -ge 2 ] || die "--verify requires <bundle_dir>"; MODE="verify"; BUNDLE="$2"; shift 2 ;;
        --restore) [ $# -ge 2 ] || die "--restore requires <bundle_dir>"; MODE="restore"; BUNDLE="$2"; shift 2 ;;
        --src) [ $# -ge 2 ] || die "--src requires <dir>"; SRC="$2"; shift 2 ;;
        --dst) [ $# -ge 2 ] || die "--dst requires <dir>"; DST="$2"; shift 2 ;;
        --usb|--usb-root) [ $# -ge 2 ] || die "$1 requires <dir>"; USB="$2"; shift 2 ;;
        --label) [ $# -ge 2 ] || die "--label requires <name>"; LABEL="$2"; shift 2 ;;
        --dry-run) DRY_RUN=1; shift ;;
        --force) FORCE=1; shift ;;
        *) die "usage: kaeru-usb-backup <--export --src <dir> --usb <dir> [--label <name>] | --list [--usb-root <dir>] | --verify <bundle_dir> | --restore <bundle_dir> --dst <dir> [--dry-run] [--force]>" ;;
    esac
done

case "$MODE" in
    export)  cmd_export "$SRC" "$USB" "$LABEL" ;;
    list)    cmd_list "$USB" ;;
    verify)  verify_bundle "$BUNDLE"; echo "VERIFY_OK dir=$BUNDLE" ;;
    restore) cmd_restore "$BUNDLE" "$DST" "$DRY_RUN" "$FORCE" ;;
    *) die "usage: kaeru-usb-backup <--export | --list | --verify <bundle_dir> | --restore <bundle_dir> --dst <dir>>" ;;
esac
