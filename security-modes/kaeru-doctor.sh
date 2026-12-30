#!/system/bin/sh
# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: GPL-3.0-only
# Unified Ryū KaeruOS self-audit & Evil-Maid boot tripwire (/system_ext/bin/kaeru-doctor.sh).
#
# Checks OTA guard, SELinux enforcing, active posture/firewall guard, Slot B LUKS2 header,
# ryu_shared status, AVB/rollback state, and SHA-256 digests of boot_a/boot_b/vbmeta_a/vbmeta_b
# and the Slot B LUKS2 header against /data/system/kaeru/boot-digests.sha256.
#
# Usage:
#   kaeru-doctor.sh [check]     human-readable audit (exit 1 on tamper or critical failure)
#   kaeru-doctor.sh baseline    record current boot/vbmeta/LUKS2 digests (mode 0600)
#   kaeru-doctor.sh json        machine-readable JSON status summary

PATH="/system_ext/bin:/system/bin:/vendor/bin:${PATH:-/system/bin}"
export PATH

STATE_DIR="${KAERU_STATE_DIR:-/data/local/kaeru}"
DIGEST_FILE="${KAERU_DOCTOR_DIGESTS:-/data/system/kaeru/boot-digests.sha256}"
BY_NAME="${KAERU_BY_NAME:-/dev/block/by-name}"
OTA_GUARD="${KAERU_OTA_GUARD:-/system_ext/bin/kaeru-ota-guard}"
RYU_SHARED="${KAERU_RYU_SHARED:-/system_ext/bin/ryu-shared.sh}"
GLYPH_BIN="${KAERU_GLYPH_BIN:-/system_ext/bin/kaeru-glyph}"
SLOTB_LUKS_DEV="${KAERU_SLOTB_LUKS_DEV:-}"
# Default nested p2 offset on 55 GiB sda14? Usually read via ryu_linux or override in tests.
SLOTB_LUKS_HEADER_BYTES=65536

refuse_symlink() {
    [ ! -L "$1" ] || { echo "[kaeru-doctor] ERROR: refusing symlink at $1" >&2; exit 1; }
}

json_esc() {
    printf '%s' "$1" | sed 's/\\/\\\\/g; s/"/\\"/g' | tr -d '\r\n\t'
}

read_hex() {
    od -An -tx1 -j "$2" -N "$3" "$1" 2>/dev/null | tr -d ' \t\r\n'
}

probe_luks_header() {
    _dev="$1"
    [ -n "$_dev" ] && [ -r "$_dev" ] || { echo unreadable; return 0; }
    for _off in 0 16384; do
        _m=$(read_hex "$_dev" "$_off" 6)
        case "$_m" in
            4c554b53babe|534b554cbabe) echo luks2; return 0 ;;
        esac
    done
    echo missing
}

compute_digests() {
    for _p in boot_a boot_b vbmeta_a vbmeta_b; do
        _f="$BY_NAME/$_p"
        [ -r "$_f" ] || continue
        _h=$(sha256sum "$_f" 2>/dev/null | awk '{print $1}')
        [ -n "$_h" ] && echo "$_h  $_p"
    done
    _luks="$SLOTB_LUKS_DEV"
    [ -n "$_luks" ] || _luks="$BY_NAME/ryu_linux"
    if [ -r "$_luks" ]; then
        _lh=$(dd if="$_luks" bs=65536 count=1 2>/dev/null | sha256sum | awk '{print $1}')
        [ -n "$_lh" ] && echo "$_lh  slotb_luks_header"
    fi
}

cmd_baseline() {
    _dir=$(dirname "$DIGEST_FILE")
    refuse_symlink "$_dir"
    mkdir -p "$_dir" || exit 1
    chmod 700 "$_dir"
    refuse_symlink "$DIGEST_FILE"
    _cur=$(compute_digests)
    [ -n "$_cur" ] || { echo "[kaeru-doctor] ERROR: no readable boot partitions to baseline" >&2; exit 1; }
    _tmp=$(mktemp "$_dir/.boot-digests.XXXXXX") || exit 1
    chmod 600 "$_tmp"
    if ! printf '%s\n' "$_cur" > "$_tmp" || ! mv -f "$_tmp" "$DIGEST_FILE"; then
        rm -f "$_tmp"
        echo "[kaeru-doctor] ERROR: failed to write $DIGEST_FILE" >&2
        exit 1
    fi
    echo "[kaeru-doctor] Saved boot digest baseline to $DIGEST_FILE"
}

notify_tamper() {
    _msg="$1"
    [ -x "$GLYPH_BIN" ] && "$GLYPH_BIN" cue warn >/dev/null 2>&1 || true
    command -v cmd >/dev/null 2>&1 && cmd notification post -S bigtext -t "EVIL-MAID ALERT" kaeru_doctor "$_msg" >/dev/null 2>&1 || true
    echo "[kaeru-doctor] TAMPER DETECTED: $_msg" >&2
}

run_audit() {
    AS_JSON="${1:-0}"
    TAMPER=0
    CRITICAL=0

    # 1. SELinux
    SELINUX=$(getenforce 2>/dev/null || echo unknown)
    [ "$SELINUX" = "Enforcing" ] || CRITICAL=1

    # 2. Posture & guard
    POSTURE=$(cat "$STATE_DIR/mode" 2>/dev/null || echo unknown)
    GUARD=$(cat "$STATE_DIR/guard" 2>/dev/null || echo unknown)

    # 3. OTA guard
    OTA_STATE="missing"
    OTA_ALLOW="unknown"
    OTA_OTHER="unknown"
    if [ -x "$OTA_GUARD" ]; then
        _og=$("$OTA_GUARD" status 2>/dev/null || true)
        OTA_OTHER=$(printf '%s\n' "$_og" | sed -n 's/^other_slot_kind=//p' | head -n 1)
        OTA_ALLOW=$(printf '%s\n' "$_og" | sed -n 's/^allow_over_linux=//p' | head -n 1)
        OTA_STATE="ok"
        if [ "$OTA_OTHER" = "linux" ] && [ "$OTA_ALLOW" = "1" ]; then
            OTA_STATE="warn_allow_over_linux"
        fi
    fi

    # 4. Slot B LUKS2 header
    _luks_target="$SLOTB_LUKS_DEV"
    [ -n "$_luks_target" ] || _luks_target="$BY_NAME/ryu_linux"
    SLOTB_LUKS=$(probe_luks_header "$_luks_target")

    # 5. ryu_shared
    SHARED_STATE="unavailable"
    if [ -x "$RYU_SHARED" ]; then
        SHARED_STATE=$("$RYU_SHARED" status 2>/dev/null | sed -n 's/^state=//p' | head -n 1)
        [ -n "$SHARED_STATE" ] || SHARED_STATE="unknown"
    fi

    # 6. AVB / bootloader state
    VBS=$(getprop ro.boot.verifiedbootstate 2>/dev/null || echo unknown)
    FLASH_LOCKED=$(getprop ro.boot.flash.locked 2>/dev/null || echo unknown)
    VBMETA_DIGEST=$(getprop ro.boot.vbmeta.digest 2>/dev/null || echo "")

    # 7. Evil-Maid boot tripwire
    TRIPWIRE="no_baseline"
    TRIPWIRE_DETAIL=""
    if [ -L "$DIGEST_FILE" ]; then
        TRIPWIRE="tamper"
        TRIPWIRE_DETAIL="baseline file is a symlink"
        TAMPER=1
    elif [ -e "$DIGEST_FILE" ]; then
            _cur=$(compute_digests)
            _bad=""
            while IFS= read -r _line || [ -n "$_line" ]; do
                [ -n "$_line" ] || continue
                _want_h=$(printf '%s' "$_line" | awk '{print $1}')
                _name=$(printf '%s' "$_line" | awk '{print $2}')
                _got_h=$(printf '%s\n' "$_cur" | awk -v n="$_name" '$2 == n {print $1; exit}')
                if [ -z "$_got_h" ]; then
                    _bad="${_bad:+$_bad,}${_name}:missing"
                elif [ "$_got_h" != "$_want_h" ]; then
                    _bad="${_bad:+$_bad,}${_name}:changed"
                fi
            done < "$DIGEST_FILE"
            if [ -n "$_bad" ]; then
                TRIPWIRE="tamper"
                TRIPWIRE_DETAIL="$_bad"
                TAMPER=1
                notify_tamper "Boot/header digest mismatch: $_bad"
            else
                TRIPWIRE="ok"
            fi
    fi

    if [ "$AS_JSON" = "1" ]; then
        printf '{"selinux":"%s","posture":"%s","guard":"%s","ota_guard":"%s","ota_other_slot":"%s","ota_allow_over_linux":"%s","slotb_luks":"%s","ryu_shared":"%s","verified_boot":"%s","flash_locked":"%s","vbmeta_digest":"%s","tripwire":"%s","tripwire_detail":"%s","tamper":%s}\n' \
            "$(json_esc "$SELINUX")" "$(json_esc "$POSTURE")" "$(json_esc "$GUARD")" \
            "$(json_esc "$OTA_STATE")" "$(json_esc "$OTA_OTHER")" "$(json_esc "$OTA_ALLOW")" \
            "$(json_esc "$SLOTB_LUKS")" "$(json_esc "$SHARED_STATE")" \
            "$(json_esc "$VBS")" "$(json_esc "$FLASH_LOCKED")" "$(json_esc "$VBMETA_DIGEST")" \
            "$(json_esc "$TRIPWIRE")" "$(json_esc "$TRIPWIRE_DETAIL")" \
            "$([ "$TAMPER" = 1 ] && echo true || echo false)"
    else
        echo "selinux=$SELINUX"
        echo "posture=$POSTURE"
        echo "guard=$GUARD"
        echo "ota_guard=$OTA_STATE"
        echo "ota_other_slot=$OTA_OTHER"
        echo "ota_allow_over_linux=$OTA_ALLOW"
        echo "slotb_luks=$SLOTB_LUKS"
        echo "ryu_shared=$SHARED_STATE"
        echo "verified_boot=$VBS"
        echo "flash_locked=$FLASH_LOCKED"
        echo "tripwire=$TRIPWIRE"
        [ -z "$TRIPWIRE_DETAIL" ] || echo "tripwire_detail=$TRIPWIRE_DETAIL"
    fi

    [ "$TAMPER" = 0 ] && [ "$CRITICAL" = 0 ]
}

case "${1:-check}" in
    check)    run_audit 0 ;;
    json)     run_audit 1 ;;
    baseline) cmd_baseline ;;
    *) echo "usage: kaeru-doctor.sh <check|baseline|json>" >&2; exit 2 ;;
esac
