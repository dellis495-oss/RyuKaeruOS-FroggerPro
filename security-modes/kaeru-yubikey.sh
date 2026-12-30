#!/system/bin/sh
# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: GPL-3.0-only
# Ryū KaeruOS YubiKey hardware security helper (/system_ext/bin/kaeru-yubikey.sh).
#
# Manages enrolled YubiKey metadata (serial, slot, challenge_hex, mode) and pipes
# HMAC-SHA1 challenge-response secrets strictly over stdin to ryu-shared.sh or
# kaeru-vault. Never writes secrets to disk, argv, environment, or logs.
#
# Usage (as root):
#   kaeru-yubikey.sh status
#   kaeru-yubikey.sh enroll <ryu-shared|vault:<name>> <serial> <slot 1|2> [challenge_hex] [mode]
#   kaeru-yubikey.sh unlock-shared        (composite mode reads base passphrase from stdin)
#   kaeru-yubikey.sh unlock-vault <name>  (composite mode reads base passphrase from stdin)
#   kaeru-yubikey.sh allow-usb <on|off>   (allowlist VID 1050 during USB lockdown)
#   kaeru-yubikey.sh lock-on-remove <on|off>
#   kaeru-yubikey.sh on-remove            (lock shared/vaults if enabled & no YubiKey present)

PATH="/system_ext/bin:/system/bin:/vendor/bin:${PATH:-/system/bin}"
export PATH

STATE_DIR="${KAERU_STATE_DIR:-/data/local/kaeru}"
CONF="$STATE_DIR/yubikey.conf"
SYS_USB="${KAERU_SYS_USB:-/sys/bus/usb/devices}"
YKCHALRESP="${KAERU_YKCHALRESP:-ykchalresp}"
CRYPTSETUP_BIN="${KAERU_CRYPTSETUP:-cryptsetup}"
RYU_SHARED="${KAERU_RYU_SHARED:-/system_ext/bin/ryu-shared.sh}"
RYU_SHARED_DEV="${RYU_SHARED_DEV:-}"
RYU_SHARED_MNT="${RYU_SHARED_MNT:-/data/local/ryu-shared}"
RYU_SHARED_MAPPER="${RYU_SHARED_MAPPER:-ryu-shared}"
RYU_SHARED_SECTORS="52428760"
RYU_SHARED_START_SECTOR="62914560"
RYU_LINUX_DEV="${RYU_LINUX_DEV:-/dev/block/by-name/ryu_linux}"
VAULT_DIR="${KAERU_VAULT_DIR:-/data/local/kaeru/vaults}"
VAULT_MNT_BASE="${KAERU_VAULT_MNT_BASE:-/data/local/kaeru/mnt}"
VAULT_BIN="${KAERU_VAULT_BIN:-/system_ext/bin/kaeru-vault}"
BFU_BIN="${KAERU_BFU_BIN:-/system_ext/bin/kaeru-bfu}"

YK_SERIAL=""
YK_SLOT=""
YK_CHALLENGE=""
YK_MODE="hmac-sha1-composite"
YK_TARGET=""
YK_ALLOW_USB=0
YK_LOCK_ON_REMOVE=0

log() { echo "[kaeru-yubikey] $*"; }
die() { echo "[kaeru-yubikey] ERROR: $*" >&2; exit 1; }

require_root() {
    [ "$(id -u)" = 0 ] || [ -n "${KAERU_YUBIKEY_TEST:-}" ] || die "run as root"
}

refuse_symlink() {
    [ ! -L "$1" ] || die "refusing symlink at $1"
}

valid_hex64() {
    case "$1" in
        *[!0-9a-fA-F]*) return 1 ;;
    esac
    [ "${#1}" -eq 64 ]
}

valid_hex40() {
    case "$1" in
        *[!0-9a-fA-F]*) return 1 ;;
    esac
    [ "${#1}" -eq 40 ]
}

valid_serial() {
    case "$1" in
        ""|*[!0-9]*) return 1 ;;
    esac
    [ "${#1}" -le 16 ]
}

valid_vault_name() {
    case "$1" in
        ""|*[!A-Za-z0-9_-]*) return 1 ;;
        *) return 0 ;;
    esac
}

valid_target() {
    case "$1" in
        ryu-shared) return 0 ;;
        vault:*) valid_vault_name "${1#vault:}" ;;
        *) return 1 ;;
    esac
}

yubikey_present() {
    for _v in "$SYS_USB"/*/idVendor; do
        [ -r "$_v" ] || continue
        _id=$(tr -d ' \t\r\n' < "$_v" 2>/dev/null || true)
        case "$_id" in
            1050) return 0 ;;
        esac
    done
    return 1
}

yubikey_count() {
    _c=0
    for _v in "$SYS_USB"/*/idVendor; do
        [ -r "$_v" ] || continue
        _id=$(tr -d ' \t\r\n' < "$_v" 2>/dev/null || true)
        [ "$_id" = "1050" ] && _c=$((_c + 1))
    done
    echo "$_c"
}

# Safe key=value parser: never sources config as shell code.
load_conf() {
    YK_SERIAL=""
    YK_SLOT=""
    YK_CHALLENGE=""
    YK_MODE="hmac-sha1-composite"
    YK_TARGET=""
    YK_ALLOW_USB=0
    YK_LOCK_ON_REMOVE=0
    refuse_symlink "$CONF"
    [ -e "$CONF" ] || return 0
    while IFS='=' read -r _k _v || [ -n "$_k" ]; do
        case "$_k" in
            SERIAL) valid_serial "$_v" && YK_SERIAL="$_v" ;;
            SLOT) case "$_v" in 1|2) YK_SLOT="$_v" ;; esac ;;
            CHALLENGE_HEX) valid_hex64 "$_v" && YK_CHALLENGE=$(printf '%s' "$_v" | tr 'A-F' 'a-f') ;;
            MODE) case "$_v" in hmac-sha1-composite|hmac-sha1-only) YK_MODE="$_v" ;; esac ;;
            TARGET) valid_target "$_v" && YK_TARGET="$_v" ;;
            ALLOW_USB) case "$_v" in 0|1) YK_ALLOW_USB="$_v" ;; esac ;;
            LOCK_ON_REMOVE) case "$_v" in 0|1) YK_LOCK_ON_REMOVE="$_v" ;; esac ;;
        esac
    done < "$CONF"
}

save_conf() {
    refuse_symlink "$STATE_DIR"
    mkdir -p "$STATE_DIR" || die "cannot create $STATE_DIR"
    chmod 700 "$STATE_DIR"
    refuse_symlink "$CONF"
    _tmp=$(mktemp "$STATE_DIR/.yubikey.conf.XXXXXX") || die "cannot create temp config"
    chmod 600 "$_tmp"
    if ! printf 'TARGET=%s\nSERIAL=%s\nSLOT=%s\nCHALLENGE_HEX=%s\nMODE=%s\nALLOW_USB=%s\nLOCK_ON_REMOVE=%s\n' \
            "$YK_TARGET" "$YK_SERIAL" "$YK_SLOT" "$YK_CHALLENGE" "$YK_MODE" "$YK_ALLOW_USB" "$YK_LOCK_ON_REMOVE" > "$_tmp" ||
        ! mv -f "$_tmp" "$CONF"; then
        rm -f "$_tmp"
        die "cannot write $CONF"
    fi
}

gen_challenge() {
    od -An -N32 -tx1 /dev/urandom 2>/dev/null | tr -d ' \t\r\n'
}

# Emit raw binary bytes for a validated 40-char hex HMAC-SHA1 response.
hex_to_raw() {
    _h="$1"
    while [ -n "$_h" ]; do
        _byte=${_h%"${_h#??}"}
        _h=${_h#??}
        # shellcheck disable=SC2059
        printf "\\$(printf '%03o' "0x$_byte")"
    done
}

# Run cryptsetup with exact raw secret bytes on stdin (no trailing newline, preserving 0x00 and 0x0a):
#   hmac-sha1-composite: utf8(passphrase) + 0x00 + raw_20byte_hmac
#   hmac-sha1-only:      raw_20byte_hmac
# Matches Linux ryu-yubikey and Shared Contract #27 §4 byte-for-byte.
run_cryptsetup_open_with_yubikey() {
    _dev="$1"
    _mapper="$2"
    yubikey_present || die "no YubiKey (VID 1050) connected"
    [ -n "$YK_SLOT" ] && [ -n "$YK_CHALLENGE" ] || die "no YubiKey enrolled (run enroll first)"
    command -v "$YKCHALRESP" >/dev/null 2>&1 || [ -x "$YKCHALRESP" ] \
        || die "ykchalresp not available ($YKCHALRESP)"
    command -v "$CRYPTSETUP_BIN" >/dev/null 2>&1 || [ -x "$CRYPTSETUP_BIN" ] \
        || die "cryptsetup not available ($CRYPTSETUP_BIN)"

    _base=""
    if [ "$YK_MODE" = "hmac-sha1-composite" ]; then
        IFS= read -r _base || true
        [ -n "$_base" ] || die "hmac-sha1-composite requires base passphrase on stdin"
    fi

    _resp=$("$YKCHALRESP" "-$YK_SLOT" -x "$YK_CHALLENGE" 2>/dev/null | tr -d ' \t\r\n') \
        || die "YubiKey challenge-response failed"
    valid_hex40 "$_resp" || die "unexpected YubiKey response format"
    _resp=$(printf '%s' "$_resp" | tr 'A-F' 'a-f')

    _cs_opts="--disable-locks"
    [ -d /run/cryptsetup ] && _cs_opts=""

    _cs_rc=0
    if [ "$YK_MODE" = "hmac-sha1-only" ]; then
        hex_to_raw "$_resp" | "$CRYPTSETUP_BIN" $_cs_opts open --type luks2 --key-file=- "$_dev" "$_mapper" || _cs_rc=$?
    else
        { printf '%s\000' "$_base"; hex_to_raw "$_resp"; } | "$CRYPTSETUP_BIN" $_cs_opts open --type luks2 --key-file=- "$_dev" "$_mapper" || _cs_rc=$?
    fi
    _base=""
    _resp=""
    return "$_cs_rc"
}

mapper_node() {
    if [ -e "/dev/mapper/$1" ]; then echo "/dev/mapper/$1"
    elif [ -e "/dev/block/mapper/$1" ]; then echo "/dev/block/mapper/$1"
    fi
}

is_mounted() {
    awk -v m="$1" '$2 == m { found = 1 } END { exit !found }' /proc/mounts 2>/dev/null
}

cmd_status() {
    load_conf
    _present=0
    yubikey_present && _present=1
    echo "present=$_present"
    echo "count=$(yubikey_count)"
    echo "enrolled=$([ -n "$YK_SERIAL" ] && [ -n "$YK_CHALLENGE" ] && echo 1 || echo 0)"
    echo "target=$YK_TARGET"
    echo "serial=$YK_SERIAL"
    echo "slot=$YK_SLOT"
    echo "mode=$YK_MODE"
    echo "allow_usb=$YK_ALLOW_USB"
    echo "lock_on_remove=$YK_LOCK_ON_REMOVE"
    echo "challenge_set=$([ -n "$YK_CHALLENGE" ] && echo 1 || echo 0)"
}

cmd_enroll() {
    _tgt="${1:-}"
    _ser="${2:-}"
    _slot="${3:-}"
    _chal="${4:-}"
    _mode="${5:-hmac-sha1-composite}"
    valid_target "$_tgt" || die "usage: kaeru-yubikey.sh enroll <ryu-shared|vault:<name>> <serial> <slot 1|2> [challenge_hex] [mode]"
    valid_serial "$_ser" || die "invalid YubiKey serial '$_ser'"
    case "$_slot" in
        1|2) ;;
        *) die "slot must be 1 or 2" ;;
    esac
    case "$_mode" in
        hmac-sha1-composite|hmac-sha1-only) ;;
        *) die "mode must be hmac-sha1-composite or hmac-sha1-only" ;;
    esac
    if [ -z "$_chal" ]; then
        _chal=$(gen_challenge)
    fi
    valid_hex64 "$_chal" || die "challenge_hex must be exactly 64 hex characters (32 bytes)"

    load_conf
    YK_TARGET="$_tgt"
    YK_SERIAL="$_ser"
    YK_SLOT="$_slot"
    YK_CHALLENGE=$(printf '%s' "$_chal" | tr 'A-F' 'a-f')
    YK_MODE="$_mode"
    save_conf
    log "Enrolled YubiKey serial=$YK_SERIAL slot=$YK_SLOT target=$YK_TARGET mode=$YK_MODE"
}

cmd_unlock_shared() {
    load_conf
    refuse_symlink "$RYU_SHARED_MNT"
    if is_mounted "$RYU_SHARED_MNT"; then
        log "Shared volume already unlocked at $RYU_SHARED_MNT"
        return 0
    fi
    # Fail closed if the mapper already exists unmounted (never bypass key verification).
    [ -z "$(mapper_node "$RYU_SHARED_MAPPER")" ] || die "mapper $RYU_SHARED_MAPPER already exists unmounted; lock it first"

    _created_p3=0
    _p3="$RYU_SHARED_DEV"
    if [ -z "$_p3" ]; then
        _p3=$(dmctl getpath ryu-shared-p3 2>/dev/null || true)
        if [ -z "$_p3" ] || [ ! -b "$_p3" ]; then
            dmctl create ryu-shared-p3 linear 0 "$RYU_SHARED_SECTORS" "$RYU_LINUX_DEV" "$RYU_SHARED_START_SECTOR" >/dev/null 2>&1 \
                || die "cannot map p3 of $RYU_LINUX_DEV"
            _created_p3=1
            _p3=$(dmctl getpath ryu-shared-p3 2>/dev/null || true)
        fi
    fi
    [ -n "$_p3" ] || die "could not resolve shared volume block device"

    if ! run_cryptsetup_open_with_yubikey "$_p3" "$RYU_SHARED_MAPPER"; then
        [ "$_created_p3" = 1 ] && dmctl delete ryu-shared-p3 >/dev/null 2>&1 || true
        die "YubiKey unlock failed for $RYU_SHARED_MAPPER"
    fi
    if [ -z "${KAERU_YUBIKEY_TEST:-}" ]; then
        _dm=$(mapper_node "$RYU_SHARED_MAPPER")
        [ -n "$_dm" ] || { [ "$_created_p3" = 1 ] && dmctl delete ryu-shared-p3 >/dev/null 2>&1 || true; die "mapper device did not appear"; }
        mkdir -p "$RYU_SHARED_MNT" && chmod 0700 "$RYU_SHARED_MNT"
        if ! mount -t ext4 -o noatime,nodev,nosuid "$_dm" "$RYU_SHARED_MNT"; then
            _cs_opts="--disable-locks"; [ -d /run/cryptsetup ] && _cs_opts=""
            "$CRYPTSETUP_BIN" $_cs_opts close "$RYU_SHARED_MAPPER" >/dev/null 2>&1 || true
            [ "$_created_p3" = 1 ] && dmctl delete ryu-shared-p3 >/dev/null 2>&1 || true
            die "mount failed on $_dm"
        fi
    fi
    log "Unlocked $RYU_SHARED_MAPPER via YubiKey"
}

cmd_unlock_vault() {
    _name="${1:-}"
    valid_vault_name "$_name" || die "invalid vault name '$_name'"
    load_conf
    _img="$VAULT_DIR/$_name.luks"
    _mnt="$VAULT_MNT_BASE/$_name"
    _mapper="kaeru_vault_$_name"
    refuse_symlink "$_img"
    refuse_symlink "$_mnt"
    [ -f "$_img" ] || die "vault '$_name' not found at $_img"
    if is_mounted "$_mnt"; then
        log "Vault '$_name' already open at $_mnt"
        return 0
    fi
    [ -z "$(mapper_node "$_mapper")" ] || die "mapper $_mapper already exists unmounted; lock it first"

    if [ -n "${KAERU_YUBIKEY_TEST:-}" ]; then
        run_cryptsetup_open_with_yubikey "$_img" "$_mapper" || die "YubiKey unlock failed for vault '$_name'"
        log "Unlocked vault '$_name' via YubiKey"
        return 0
    fi
    _ldev=$(losetup -sf "$_img") || die "losetup failed for $_img"
    if ! run_cryptsetup_open_with_yubikey "$_ldev" "$_mapper"; then
        losetup -d "$_ldev" >/dev/null 2>&1 || true
        die "YubiKey unlock failed for vault '$_name'"
    fi
    _dm=$(mapper_node "$_mapper")
    [ -n "$_dm" ] || { losetup -d "$_ldev" >/dev/null 2>&1 || true; die "mapper device did not appear"; }
    mkdir -p "$_mnt" && chmod 0700 "$_mnt"
    if ! mount -t ext4 -o noatime,nosuid,nodev "$_dm" "$_mnt"; then
        _cs_opts="--disable-locks"; [ -d /run/cryptsetup ] && _cs_opts=""
        "$CRYPTSETUP_BIN" $_cs_opts close "$_mapper" >/dev/null 2>&1 || true
        losetup -d "$_ldev" >/dev/null 2>&1 || true
        die "mount failed on $_dm"
    fi
    log "Unlocked vault '$_name' via YubiKey at $_mnt"
}

cmd_allow_usb() {
    load_conf
    case "${1:-}" in
        on|1)  YK_ALLOW_USB=1 ;;
        off|0) YK_ALLOW_USB=0 ;;
        *) die "usage: kaeru-yubikey.sh allow-usb <on|off>" ;;
    esac
    save_conf
    if [ -x "$BFU_BIN" ]; then
        "$BFU_BIN" yubikey-allow "${1:-}" >/dev/null 2>&1 || true
    fi
    log "USB lockdown YubiKey VID 1050 allowlist: $YK_ALLOW_USB"
}

cmd_lock_on_remove() {
    load_conf
    case "${1:-}" in
        on|1)  YK_LOCK_ON_REMOVE=1 ;;
        off|0) YK_LOCK_ON_REMOVE=0 ;;
        *) die "usage: kaeru-yubikey.sh lock-on-remove <on|off>" ;;
    esac
    save_conf
    log "Lock on YubiKey removal: $YK_LOCK_ON_REMOVE"
}

cmd_on_remove() {
    load_conf
    [ "$YK_LOCK_ON_REMOVE" = 1 ] || return 0
    if yubikey_present; then
        log "YubiKey still present; not locking."
        return 0
    fi
    log "YubiKey removed: locking vaults and shared volume."
    [ -x "$VAULT_BIN" ] && "$VAULT_BIN" close-all >/dev/null 2>&1 || true
    [ -x "$RYU_SHARED" ] && "$RYU_SHARED" lock --force >/dev/null 2>&1 || true
}

require_root
cmd="${1:-status}"
[ $# -gt 0 ] && shift
case "$cmd" in
    status)          cmd_status ;;
    enroll)          cmd_enroll "$@" ;;
    unlock-shared)   cmd_unlock_shared ;;
    unlock-vault)    cmd_unlock_vault "$@" ;;
    allow-usb)       cmd_allow_usb "$@" ;;
    lock-on-remove)  cmd_lock_on_remove "$@" ;;
    on-remove)       cmd_on_remove ;;
    *) die "usage: kaeru-yubikey.sh <status|enroll|unlock-shared|unlock-vault <name>|allow-usb <on|off>|lock-on-remove <on|off>|on-remove>" ;;
esac
