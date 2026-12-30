#!/system/bin/sh
# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: GPL-3.0-only
# Ryū KaeruOS BFU Auto-Reboot & Lock-Screen USB Data Lockdown watchdog (/system_ext/bin/kaeru-bfu).
#
# - BFU Auto-Reboot: if the device stays continuously locked for BFU_HOURS (>0), triggers a
#   clean reboot to Before-First-Unlock (BFU) so File-Based Encryption (FBE) keys are evicted
#   from RAM (GrapheneOS-style idle auto-reboot).
# - USB Data Lockdown: if USB_LOCKDOWN=1, disables USB data (charging-only) whenever the
#   keyguard is locked and restores the prior sys.usb.config on unlock.
#
# Config: /data/local/kaeru/bfu.conf
# Usage (as root):
#   kaeru-bfu status
#   kaeru-bfu set-hours <0|1..168>
#   kaeru-bfu usb-lockdown <on|off>
#   kaeru-bfu start        (start the watchdog if bfu.conf enables it)
#   kaeru-bfu daemon

STATE_DIR="/data/local/kaeru"
CONF="$STATE_DIR/bfu.conf"
PIDFILE="$STATE_DIR/bfu.pid"
SAVED_USB="$STATE_DIR/usb.saved"
PROC_DIR=/proc

BFU_HOURS=0
USB_LOCKDOWN=0
USB_ALLOW_YUBIKEY=0

log() { echo "[kaeru-bfu] $*"; }
die() { echo "[kaeru-bfu] ERROR: $*" >&2; exit 1; }

load_conf() {
    BFU_HOURS=0
    USB_LOCKDOWN=0
    USB_ALLOW_YUBIKEY=0
    [ -f "$CONF" ] || return 0
    while IFS='=' read -r k v || [ -n "$k" ]; do
        case "$k" in
            BFU_HOURS)
                case "$v" in
                    ""|*[!0-9]*) ;;
                    *)
                        v=$(printf '%s' "$v" | sed 's/^0*//')
                        [ -n "$v" ] || v=0
                        [ "$v" -le 168 ] 2>/dev/null && BFU_HOURS="$v"
                        ;;
                esac
                ;;
            USB_LOCKDOWN)
                case "$v" in
                    0|1) USB_LOCKDOWN="$v" ;;
                esac
                ;;
            USB_ALLOW_YUBIKEY)
                case "$v" in
                    0|1) USB_ALLOW_YUBIKEY="$v" ;;
                esac
                ;;
        esac
    done < "$CONF"
}

save_conf() {
    mkdir -p "$STATE_DIR"
    chmod 700 "$STATE_DIR"
    tmp=$(mktemp "$STATE_DIR/.bfu.conf.XXXXXX") || die "cannot create temp config"
    chmod 600 "$tmp"
    if ! printf 'BFU_HOURS=%s\nUSB_LOCKDOWN=%s\nUSB_ALLOW_YUBIKEY=%s\n' "$BFU_HOURS" "$USB_LOCKDOWN" "$USB_ALLOW_YUBIKEY" > "$tmp" ||
        ! mv -f "$tmp" "$CONF"; then
        rm -f "$tmp"
        die "cannot write $CONF"
    fi
}

# Print locked, unlocked or unknown for the user on screen.
# `dumpsys trust` lists every user, and a Private Space or a background Lab/Dark compartment is
# locked even while the phone is in use, so only the "(current)" line counts. "unknown" means the
# framework did not answer (e.g. it is restarting); the caller then keeps the last known state
# instead of treating the phone as unlocked.
lock_state() {
    trust_out=$(dumpsys trust 2>/dev/null)
    cur_user=$(printf '%s\n' "$trust_out" | sed 's/".*"//' | grep -m 1 -F '(current)')
    case "${cur_user:-$trust_out}" in
        *deviceLocked=1*) echo locked; return ;;
        *deviceLocked=0*) echo unlocked; return ;;
    esac
    policy_out=$(dumpsys window policy 2>/dev/null)
    if [ -z "$policy_out" ]; then
        echo unknown
    elif printf '%s\n' "$policy_out" | grep -qE 'showing=true|isKeyguardLocked=true|mShowingLockscreen=true'; then
        echo locked
    else
        echo unlocked
    fi
}

SELINUX_MARKER="/data/adb/selinux-switch/permissive-boot"

# Monotonic boot-time seconds (CLOCK_BOOTTIME: advances across suspend-to-RAM and is immune
# to NTP/NITZ wall-clock jumps). Falls back to epoch seconds only if /proc/uptime is unreadable.
boottime_sec() {
    up=$(awk '{print int($1)}' /proc/uptime 2>/dev/null)
    case "$up" in
        ""|*[!0-9]*) date +%s ;;
        *) echo "$up" ;;
    esac
}

enforce_selinux_guard() {
    cur_mode=$(cat "$STATE_DIR/mode" 2>/dev/null)
    case "$cur_mode" in
        hardened|dark)
            if [ "$(getenforce 2>/dev/null)" = "Permissive" ]; then
                boot_id=$(cat /proc/sys/kernel/random/boot_id 2>/dev/null)
                if [ -n "$boot_id" ] && [ "$(cat "$SELINUX_MARKER" 2>/dev/null)" = "$boot_id" ]; then
                    return 0
                fi
                setenforce 1 2>/dev/null || true
                [ -x /system_ext/bin/kaeru-glyph ] && /system_ext/bin/kaeru-glyph cue warn >/dev/null 2>&1 || true
            fi
            ;;
    esac
}

usb_yubikey_present() {
    for _v in "${SYS_USB:-/sys/bus/usb/devices}"/*/idVendor; do
        [ -r "$_v" ] || continue
        [ "$(tr -d ' \t\r\n' < "$_v" 2>/dev/null || true)" = "1050" ] && return 0
    done
    return 1
}

usb_enforce_locked() {
    cur=$(getprop sys.usb.config 2>/dev/null)
    if [ -n "$cur" ] && [ "$cur" != "none" ]; then
        echo "$cur" > "$SAVED_USB"
        chmod 600 "$SAVED_USB" 2>/dev/null || true
        setprop sys.usb.config none 2>/dev/null || true
        svc usb setFunctions none 2>/dev/null || true
    fi
    # Optional YubiKey (VID 1050) allowlist: skip host port kill while a YubiKey is plugged in.
    if [ "$USB_ALLOW_YUBIKEY" = "1" ] && usb_yubikey_present; then
        return 0
    fi
    # Also disable USB data signaling at the HAL/port level when supported (blocks USB host/OTG too).
    cmd usb enable-usb-data false 2>/dev/null || true
}

usb_restore_unlocked() {
    cmd usb enable-usb-data true 2>/dev/null || true
    if [ -f "$SAVED_USB" ]; then
        prev=$(cat "$SAVED_USB" 2>/dev/null)
        rm -f "$SAVED_USB"
        # ADB may have been turned off since (Hardened and Dark do): do not bring it back.
        if [ "$(settings get global adb_enabled 2>/dev/null)" != 1 ]; then
            prev=$(printf '%s' "$prev" | tr ',' '\n' | grep -vx adb | tr '\n' ',')
            prev=${prev%,}
        fi
        if [ -n "$prev" ] && [ "$prev" != "none" ]; then
            setprop sys.usb.config "$prev" 2>/dev/null || true
        fi
    fi
}

# True if the PID file names a running watchdog. The file outlives a reboot, so its PID can belong
# to an unrelated process: checking only that the PID exists left the watchdog off after a reboot
# and let stop_daemon kill that other process.
daemon_alive() {
    dpid=$(cat "$PIDFILE" 2>/dev/null)
    case "$dpid" in ""|*[!0-9]*) return 1 ;; esac
    case "$(cat "$PROC_DIR/$dpid/cmdline" 2>/dev/null | tr '\000' ' ')" in
        *kaeru-bfu*" daemon "*) return 0 ;;
    esac
    return 1
}

# On the ROM the daemon is the init service kaeru_bfu (init.kaeru-security.rc). A background
# child of a oneshot service or of an app's su shell gets killed with that service's / app's
# cgroup, which left the watchdog dead after boot (2026-11-26). setsid is only the fallback for
# the standalone RyuHeart app on phones without the service.
start_daemon_bg() {
    daemon_alive && return 0
    # init.svc.kaeru_bfu only exists after the service's first start, so look for its definition.
    if grep -qs '^service kaeru_bfu ' /system_ext/etc/init/init.kaeru-security.rc; then
        setprop ctl.start kaeru_bfu
        return 0
    fi
    setsid /system/bin/sh "$0" daemon </dev/null >/dev/null 2>&1 &
}

stop_daemon() {
    daemon_alive && kill "$dpid" 2>/dev/null
    rm -f "$PIDFILE"
    usb_restore_unlocked
}

run_daemon() {
    mkdir -p "$STATE_DIR"
    echo "$$" > "$PIDFILE"
    locked_since=0
    was_locked=0
    seen_unlocked=0

    while true; do
        load_conf
        enforce_selinux_guard
        if [ "$BFU_HOURS" -le 0 ] 2>/dev/null && [ "$USB_LOCKDOWN" != "1" ]; then
            usb_restore_unlocked
            rm -f "$PIDFILE"
            exit 0
        fi

        state=$(lock_state)
        if [ "$state" = unknown ] && [ "$was_locked" = 1 ]; then
            state=locked
        fi
        if [ "$state" = locked ]; then
            now=$(boottime_sec)
            if [ "$was_locked" = 0 ]; then
                locked_since="$now"
                was_locked=1
            fi
            if [ "$USB_LOCKDOWN" = "1" ]; then
                usb_enforce_locked
            fi
            if [ "$BFU_HOURS" -gt 0 ] 2>/dev/null; then
                limit=$((BFU_HOURS * 3600))
                elapsed=$((now - locked_since))
                # Skip it if the phone was never unlocked since boot: it is already in BFU, and
                # rebooting again every BFU_HOURS would only cost alarms and calls.
                if [ "$elapsed" -ge "$limit" ] && { [ "$seen_unlocked" = 1 ] ||
                    [ "$(getprop sys.user.0.ce_available 2>/dev/null)" = true ]; }; then
                    # Lock any open vaults before rebooting to BFU.
                    [ -x /system_ext/bin/kaeru-vault ] && /system_ext/bin/kaeru-vault close-all >/dev/null 2>&1 || true
                    sync
                    svc power reboot kaeru-bfu-timeout 2>/dev/null || reboot
                    # svc returns before the shutdown runs. Force it if the framework is stuck.
                    sleep 60
                    setprop sys.powerctl reboot,kaeru-bfu-timeout 2>/dev/null || reboot
                    exit 0
                fi
            fi
        elif [ "$state" = unlocked ]; then
            # The first unlocked sample also restores USB: a watchdog that died while the phone was
            # locked left it off.
            if [ "$was_locked" = 1 ] || [ "$seen_unlocked" = 0 ]; then
                was_locked=0
                locked_since=0
                if [ "$USB_LOCKDOWN" = "1" ]; then
                    usb_restore_unlocked
                fi
            fi
            seen_unlocked=1
        fi
        # Poll faster when USB lockdown is enabled; when locked and USB lockdown is on,
        # keep polling responsive without hammering dumpsys while unlocked.
        if [ "$USB_LOCKDOWN" = "1" ]; then
            sleep 5
        else
            sleep 60
        fi
    done
}

[ "$(id -u)" = 0 ] || die "run as root"
load_conf

cmd="${1:-status}"
shift || true
case "$cmd" in
    status)
        running=0
        daemon_alive && running=1
        echo "bfu_hours=$BFU_HOURS"
        echo "usb_lockdown=$USB_LOCKDOWN"
        echo "usb_allow_yubikey=$USB_ALLOW_YUBIKEY"
        echo "daemon_running=$running"
        ;;
    set-hours)
        h="${1:-}"
        case "$h" in
            ""|*[!0-9]*) die "usage: kaeru-bfu set-hours <0|1..168>" ;;
        esac
        h=$(printf '%s' "$h" | sed 's/^0*//')
        [ -n "$h" ] || h=0
        [ "$h" -le 168 ] || die "max BFU timeout is 168 hours (7 days)"
        BFU_HOURS="$h"
        save_conf
        if [ "$BFU_HOURS" -gt 0 ] || [ "$USB_LOCKDOWN" = "1" ]; then
            start_daemon_bg
        else
            stop_daemon
        fi
        log "BFU auto-reboot set to ${BFU_HOURS}h (0 = disabled)."
        ;;
    usb-lockdown)
        case "$1" in
            on|1)  USB_LOCKDOWN=1; save_conf; start_daemon_bg; log "Lock-screen USB data lockdown ON." ;;
            off|0) USB_LOCKDOWN=0; save_conf; usb_restore_unlocked; [ "$BFU_HOURS" -le 0 ] && stop_daemon; log "Lock-screen USB data lockdown OFF." ;;
            *)     die "usage: kaeru-bfu usb-lockdown <on|off>" ;;
        esac
        ;;
    yubikey-allow)
        case "${1:-}" in
            on|1)  USB_ALLOW_YUBIKEY=1; save_conf; log "USB lockdown YubiKey VID 1050 allowlist ON." ;;
            off|0) USB_ALLOW_YUBIKEY=0; save_conf; log "USB lockdown YubiKey VID 1050 allowlist OFF." ;;
            *)     die "usage: kaeru-bfu yubikey-allow <on|off>" ;;
        esac
        ;;
    daemon)
        run_daemon
        ;;
    start)
        # Start the watchdog if bfu.conf enables either feature (used by kaeru-mode boot-init).
        if [ "$BFU_HOURS" -gt 0 ] 2>/dev/null || [ "$USB_LOCKDOWN" = "1" ]; then
            start_daemon_bg
        fi
        ;;
    *)
        die "usage: kaeru-bfu <status|set-hours <0..168>|usb-lockdown <on|off>|start|daemon>"
        ;;
esac
