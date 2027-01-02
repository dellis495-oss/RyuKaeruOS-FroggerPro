#!/system/bin/sh
# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: GPL-3.0-only
# Ryū KaeruOS: keep the Updater app from overwriting Linux on a dual-boot phone.
#
# An A/B update installs to the slot that is not running and replaces its boot images. If that
# slot holds Linux, this turns the Updater app off (and back on once the slot is Android again).
# The Linux bundles carry their root UUIDs in the boot image's kernel command line, so the first
# 4 KiB of the other slot's boot partition tell the two apart. That partition is only read.
#
#   kaeru-ota-guard check    apply the rule now (runs at every boot)
#   kaeru-ota-guard status   show what the other slot holds and what the guard did
#   kaeru-ota-guard allow    allow updates even over Linux
#   kaeru-ota-guard protect  protect Linux again (the default)
#
# An unreadable slot changes nothing: it must not cut a phone off from security updates.
# Only the Updater app is covered. Recovery sideloads and fastboot are not.

STATE_DIR=${KAERU_STATE_DIR:-/data/local/kaeru}
BY_NAME=${KAERU_BY_NAME:-/dev/block/by-name}
PKG=org.lineageos.updater
DISABLED="$STATE_DIR/ota-guard-disabled"   # users whose Updater this script turned off
ALLOW="$STATE_DIR/ota-guard-allow"

log() { echo "kaeru-ota-guard: $*"; }

other_slot() {
    case "$(getprop ro.boot.slot_suffix)" in
        _a) echo _b ;;
        _b) echo _a ;;
    esac
}

# Prints linux, other (Android or empty) or unknown (cannot be read).
other_slot_kind() {
    slot=$(other_slot)
    [ -n "$slot" ] && [ -r "$BY_NAME/boot$slot" ] || { echo unknown; return; }
    tmp=$(mktemp "$STATE_DIR/.hdr.XXXXXX" 2>/dev/null || mktemp 2>/dev/null) || { echo unknown; return; }
    dd if="$BY_NAME/boot$slot" of="$tmp" bs=4096 count=1 2>/dev/null || { rm -f "$tmp"; echo unknown; return; }
    sz=$(wc -c < "$tmp" 2>/dev/null | tr -d ' \n')
    if [ "${sz:-0}" -ne 4096 ]; then
        rm -f "$tmp"
        echo unknown
        return
    fi
    header=$(tr '\000' '\n' < "$tmp" | tr -cd '\n -~')
    rm -f "$tmp"
    if echo "$header" | grep -q '^ANDROID!' &&
        echo "$header" | grep -Eq 'pmos_(boot|root)|(^| )root=|plymouth|systemd\.'; then
        echo linux
    else
        echo other
    fi
}

users() { pm list users 2>/dev/null | sed -n 's/.*UserInfo{\([0-9][0-9]*\):.*/\1/p'; }

is_enabled() { pm list packages -e --user "$1" "$PKG" 2>/dev/null | grep -qx "package:$PKG"; }

turn_off() {
    new=0
    for u in $(users); do
        # Skip users where it is already off: either we did it, or the user did.
        is_enabled "$u" || continue
        # Record first, so an interrupted run never leaves it off without a way back.
        grep -qx "$u" "$DISABLED" 2>/dev/null || { echo "$u" >> "$DISABLED"; new=1; }
        pm disable-user --user "$u" "$PKG" >/dev/null 2>&1 || log "WARNING: could not turn off the Updater for user $u"
    done
    [ "$new" = 1 ] || return 0
    log "Updater turned off: the other slot holds Linux"
    cmd notification post -S bigtext -t "Updates are off to protect Linux" kaeru_ota_guard \
        "An update would overwrite the Linux system on the other slot. Update from the PC instead, or run: su -c 'kaeru-ota-guard allow'" \
        >/dev/null 2>&1 || true
}

turn_on() {
    [ -f "$DISABLED" ] || return 0
    left=""
    while IFS= read -r u || [ -n "$u" ]; do
        [ -n "$u" ] || continue
        users | grep -qx "$u" || continue
        pm enable --user "$u" "$PKG" >/dev/null 2>&1 </dev/null || left="$left $u"
    done < "$DISABLED"
    if [ -n "$left" ]; then
        log "WARNING: could not turn the Updater back on for user(s)$left"
        printf '%s\n' $left > "$DISABLED"
        return 1
    fi
    rm -f "$DISABLED"
    log "Updater turned back on"
}

check() {
    if [ -e "$ALLOW" ]; then turn_on; return; fi
    case "$(other_slot_kind)" in
        linux) turn_off ;;
        other) turn_on ;;
        *) log "cannot read the other slot; nothing changed" ;;
    esac
}

[ "$(id -u)" = 0 ] || [ -n "$KAERU_OTA_GUARD_TEST" ] || { log "needs root" >&2; exit 1; }
mkdir -p "$STATE_DIR"
case "${1:-status}" in
    check) check ;;
    allow) : > "$ALLOW"; check; log "updates allowed; an update will replace Linux on the other slot" ;;
    protect) rm -f "$ALLOW"; check ;;
    status)
        echo "other_slot=$(other_slot)"
        echo "other_slot_kind=$(other_slot_kind)"
        echo "allow_over_linux=$([ -e "$ALLOW" ] && echo 1 || echo 0)"
        echo "updater_off_for_users=$(cat "$DISABLED" 2>/dev/null | tr '\n' ' ' | sed 's/ $//')"
        ;;
    *) echo "usage: kaeru-ota-guard <check|status|allow|protect>" >&2; exit 2 ;;
esac
