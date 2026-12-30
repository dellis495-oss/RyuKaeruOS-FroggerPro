#!/system/bin/sh
# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: GPL-3.0-only
# Safe USB ConfigFS gadget switcher (/system_ext/bin/kaeru-usb-gadget.sh).
#
# Usage (as root):
#   kaeru-usb-gadget.sh status
#   kaeru-usb-gadget.sh set <lockdown|ncm|hid|mass-storage-ro <iso>|adb>
#
# Safety guarantees:
# - mass-storage-ro strictly refuses symlinks, paths outside shared storage, non-.iso/.img
#   extensions, and any LUN where ro != 1 after setting.
# - adb is refused while Hardened or Dark posture is active.

PATH="/system_ext/bin:/system/bin:/vendor/bin:${PATH:-/system/bin}"
export PATH

GADGET_DIR="${KAERU_GADGET_DIR:-/config/usb_gadget/g1}"
STATE_DIR="${KAERU_STATE_DIR:-/data/local/kaeru}"
MODE_FILE="$STATE_DIR/mode"
ALLOWED_ROOT_PREFIXES="${KAERU_USB_ALLOWED_ROOT:-}"

log() { echo "[kaeru-usb-gadget] $*"; }
die() { echo "[kaeru-usb-gadget] ERROR: $*" >&2; exit 1; }

require_root() {
    [ "$(id -u)" = 0 ] || [ -n "${KAERU_USB_GADGET_TEST:-}" ] || die "run as root"
}

get_udc() {
    _u=$(getprop sys.usb.controller 2>/dev/null || true)
    if [ -z "$_u" ] && [ -d /sys/class/udc ]; then
        _u=$(ls /sys/class/udc 2>/dev/null | head -n 1)
    fi
    echo "$_u"
}

clear_configs() {
    [ -e "$GADGET_DIR/UDC" ] && printf '\n' > "$GADGET_DIR/UDC" 2>/dev/null || true
    for _f in "$GADGET_DIR/configs/b.1/"*; do
        [ -L "$_f" ] && rm -f "$_f"
    done
    return 0
}

cmd_status() {
    if [ ! -d "$GADGET_DIR" ]; then
        echo "gadget=unavailable"
        return 0
    fi
    _udc=$(cat "$GADGET_DIR/UDC" 2>/dev/null || true)
    _funcs=""
    for _f in "$GADGET_DIR/configs/b.1/"*; do
        [ -L "$_f" ] || continue
        _funcs="${_funcs:+$_funcs }$(basename "$_f")"
    done
    _ro=""
    [ -r "$GADGET_DIR/functions/mass_storage.0/lun.0/ro" ] && \
        _ro=$(cat "$GADGET_DIR/functions/mass_storage.0/lun.0/ro" 2>/dev/null || true)
    echo "gadget=ok"
    echo "udc=${_udc:-none}"
    echo "funcs=${_funcs:-none}"
    echo "sys_usb_config=$(getprop sys.usb.config 2>/dev/null || true)"
    [ -z "$_ro" ] || echo "mass_storage_ro=$_ro"
}

path_allowed() {
    _resolved="$1"
    if [ -n "$ALLOWED_ROOT_PREFIXES" ]; then
        case "$_resolved" in
            "$ALLOWED_ROOT_PREFIXES"/*) return 0 ;;
            *) return 1 ;;
        esac
    fi
    case "$_resolved" in
        /data/media/*|/storage/emulated/*|/mnt/user/*) return 0 ;;
        *) return 1 ;;
    esac
}

cmd_set() {
    _profile="${1:-}"
    _iso="${2:-}"
    [ -d "$GADGET_DIR" ] || die "ConfigFS gadget not present at $GADGET_DIR"
    _udc=$(get_udc)

    case "$_profile" in
        lockdown)
            clear_configs
            setprop sys.usb.config none 2>/dev/null || true
            cmd usb enable-usb-data false 2>/dev/null || true
            log "USB gadget -> lockdown (charging only)"
            ;;
        ncm)
            [ -n "$_udc" ] || die "no UDC controller found"
            clear_configs
            [ -d "$GADGET_DIR/functions/ncm.gs6" ] && _fn="ncm.gs6" || _fn="ncm.usb0"
            [ -d "$GADGET_DIR/functions/$_fn" ] || die "NCM function not present in ConfigFS"
            ln -sf "$GADGET_DIR/functions/$_fn" "$GADGET_DIR/configs/b.1/f1"
            printf '%s\n' "$_udc" > "$GADGET_DIR/UDC" || die "failed to bind UDC"
            log "USB gadget -> NCM Ethernet"
            ;;
        hid)
            [ -n "$_udc" ] || die "no UDC controller found"
            clear_configs
            [ -d "$GADGET_DIR/functions/hid.0" ] || die "HID function not present in ConfigFS"
            echo 1 > "$GADGET_DIR/functions/hid.0/protocol" 2>/dev/null || true
            echo 1 > "$GADGET_DIR/functions/hid.0/subclass" 2>/dev/null || true
            echo 8 > "$GADGET_DIR/functions/hid.0/report_length" 2>/dev/null || true
            printf '\x05\x01\x09\x06\xa1\x01\x05\x07\x19\xe0\x29\xe7\x15\x00\x25\x01\x75\x01\x95\x08\x81\x02\x95\x01\x75\x08\x81\x03\x95\x05\x75\x01\x05\x08\x19\x01\x29\x05\x91\x02\x95\x01\x75\x03\x91\x03\x95\x06\x75\x08\x15\x00\x25\x65\x05\x07\x19\x00\x29\x65\x81\x00\xc0' \
                > "$GADGET_DIR/functions/hid.0/report_desc" 2>/dev/null || true
            ln -sf "$GADGET_DIR/functions/hid.0" "$GADGET_DIR/configs/b.1/f1"
            printf '%s\n' "$_udc" > "$GADGET_DIR/UDC" || die "failed to bind UDC"
            log "USB gadget -> HID keyboard"
            ;;
        mass-storage-ro)
            [ -n "$_udc" ] || die "no UDC controller found"
            [ -n "$_iso" ] || die "usage: kaeru-usb-gadget.sh set mass-storage-ro <iso_path>"
            [ ! -L "$_iso" ] || die "refusing symlink ISO path: $_iso"
            [ -f "$_iso" ] || die "ISO file not found: $_iso"
            _real=$(readlink -f "$_iso") || die "cannot resolve $_iso"
            path_allowed "$_real" || die "ISO must be in shared storage, not $_real"
            case "$_real" in
                *.iso|*.ISO|*.img|*.IMG) ;;
                *) die "only .iso or .img files may be exported" ;;
            esac
            _lun="$GADGET_DIR/functions/mass_storage.0/lun.0"
            [ -d "$_lun" ] || die "mass_storage.0 LUN not present in ConfigFS"
            clear_configs
            # Enforce read-only strictly: verify read-back == 1 before attaching file.
            echo 1 > "$_lun/ro" 2>/dev/null || die "cannot set LUN read-only"
            [ "$(cat "$_lun/ro" 2>/dev/null)" = "1" ] || die "LUN refused read-only mode; aborting"
            echo 1 > "$_lun/removable" 2>/dev/null || true
            printf '%s\n' "$_real" > "$_lun/file" || die "cannot attach $_real"
            ln -sf "$GADGET_DIR/functions/mass_storage.0" "$GADGET_DIR/configs/b.1/f1"
            printf '%s\n' "$_udc" > "$GADGET_DIR/UDC" || die "failed to bind UDC"
            log "USB gadget -> mass-storage-ro ($_real)"
            ;;
        adb)
            _mode=$(cat "$MODE_FILE" 2>/dev/null || echo ops)
            case "$_mode" in
                hardened|dark) die "refusing ADB while $_mode posture is active" ;;
            esac
            clear_configs
            setprop sys.usb.config mtp,adb 2>/dev/null || setprop sys.usb.config adb 2>/dev/null || true
            log "USB gadget -> adb"
            ;;
        *)
            die "usage: kaeru-usb-gadget.sh set <lockdown|ncm|hid|mass-storage-ro <iso>|adb>"
            ;;
    esac
}

require_root
case "${1:-status}" in
    status) cmd_status ;;
    set) shift; cmd_set "$@" ;;
    *) die "usage: kaeru-usb-gadget.sh <status|set <lockdown|ncm|hid|mass-storage-ro <iso>|adb>>" ;;
esac
