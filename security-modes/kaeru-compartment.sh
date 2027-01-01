#!/system/bin/sh
# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: GPL-3.0-only
# Ryū KaeruOS Qubes-style Android compartment manager (/system_ext/bin/kaeru-compartment).
#
# Uses Android's multi-user UID and storage boundary to isolate untrusted or sensitive
# activities from user 0 (Personal). Each compartment is trimmed strictly to base
# necessities (minimal attack surface, no personal apps) and pre-grants KernelSU-Next
# root to RyuHeart (org.froggerpro.ryuheart) for that user's UID so chroots and
# Dark/Lab OPSEC controls work immediately without exposing KernelSU Manager inside
# the isolated compartment.
#
#   - Dark compartment : ephemeral secondary user (Tor Browser, RyuHeart w/ root,
#                        Termux:X11, Files, Settings; clearnet browsers & personal apps hidden)
#   - Lab compartment  : isolated secondary user for analyzing untrusted APKs with optional
#                        proxy (RyuHeart w/ root, PCAPdroid, App Manager, Kaeru Browser,
#                        Termux:X11, Files, Settings; personal apps hidden)
#
# Usage (as root):
#   kaeru-compartment list
#   kaeru-compartment create-dark [name]
#   kaeru-compartment create-lab [name] [proxy_host:port]
#   kaeru-compartment grant-root <user_id> [pkg]
#   kaeru-compartment switch <user_id>
#   kaeru-compartment eject
#   kaeru-compartment eject-wipe [--detach] [user_id]
#   kaeru-compartment wipe <user_id>
#   kaeru-compartment wipe-ephemeral
#   kaeru-compartment wipe-all          (duress: every user/profile except 0, incl. Private Space)

STATE_DIR="/data/local/kaeru"
DARK_USERS_FILE="$STATE_DIR/dark-users"
PENDING_WIPE_FILE="$STATE_DIR/pending-wipe-uid"

log() { echo "[kaeru-compartment] $*"; }
die() { echo "[kaeru-compartment] ERROR: $*" >&2; exit 1; }

require_root() {
    [ "$(id -u)" = 0 ] || die "run as root (su -c kaeru-compartment ...)"
}

valid_uid() {
    case "$1" in
        ""|*[!0-9]*) return 1 ;;
        0) return 1 ;;
        *) return 0 ;;
    esac
}

valid_pkg() {
    case "$1" in
        ""|*[!A-Za-z0-9._]*) return 1 ;;
        *) return 0 ;;
    esac
}

list_users() {
    # Format: id|name|flags|running
    pm list users 2>/dev/null | sed -n 's/^[[:space:]]*UserInfo{\([0-9]*\):\([^:]*\):\([^}]*\)}\(.*\)$/\1|\2|\3|\4/p'
}

find_ksud() {
    [ -x /data/adb/ksud ] && { echo /data/adb/ksud; return 0; }
    mgr_apk=$(pm path com.rifsxd.ksunext 2>/dev/null | sed -n 's/^package://p' | head -n 1)
    if [ -n "$mgr_apk" ] && [ -x "$(dirname "$mgr_apk")/lib/arm64/libksud.so" ]; then
        echo "$(dirname "$mgr_apk")/lib/arm64/libksud.so"
        return 0
    fi
    return 1
}

# Pre-grant KernelSU-Next root to a package (default: org.froggerpro.ryuheart) in user <uid>.
grant_root_for_user() {
    u="$1"
    pkg="${2:-org.froggerpro.ryuheart}"
    case "$u" in
        ""|*[!0-9]*) die "usage: kaeru-compartment grant-root <user_id> [pkg]" ;;
    esac
    valid_pkg "$pkg" || die "invalid package name '$pkg'"

    ksud=$(find_ksud) || {
        log "WARN: ksud not found; skipping KernelSU root grant for $pkg (user $u)"
        return 0
    }

    app_uid=$(pm list packages -U --user "$u" "$pkg" 2>/dev/null | awk -v p="package:$pkg" '$1 == p { sub(/^uid:/, "", $2); print $2; exit }')
    if [ -z "$app_uid" ]; then
        base_id=$(awk -v p="$pkg" '$1 == p { print $2; exit }' /data/system/packages.list 2>/dev/null)
        [ -n "$base_id" ] && app_uid=$(( u * 100000 + (base_id % 100000) ))
    fi
    if [ -n "$app_uid" ] && [ "$u" -gt 0 ] && [ "$app_uid" -lt 100000 ]; then
        app_uid=$(( u * 100000 + app_uid ))
    fi
    [ -n "$app_uid" ] || {
        log "WARN: could not resolve UID for $pkg in user $u"
        return 0
    }

    if "$ksud" profile set - <<EOF
{
  "key": "$pkg",
  "uid": $app_uid,
  "allow_su": true,
  "root": {
    "use_default": true,
    "uid": 0,
    "gid": 0,
    "groups": [0],
    "capabilities": [],
    "selinux_domain": "u:r:ksu:s0",
    "namespace": "inherited",
    "flags": []
  }
}
EOF
    then
        log "Granted KernelSU root to $pkg for user $u (uid $app_uid)."
    else
        log "WARN: ksud profile set failed for $pkg (user $u, uid $app_uid)."
    fi
}

# Install existing user-0 /data/app packages needed by this compartment.
install_compartment_apps() {
    u="$1"; shift
    for pkg in "$@"; do
        if pm path "$pkg" >/dev/null 2>&1; then
            pm install-existing --user "$u" "$pkg" >/dev/null 2>&1 && \
                log "Enabled $pkg in user $u." || \
                log "WARN: install-existing failed for $pkg in user $u."
        fi
    done
}

# Trim user <u> so ONLY base-necessity launcher apps remain visible in the app drawer.
# Non-launcher system services, IMEs, providers, and WebView stay untouched so Android
# remains 100% functional while eliminating bloat and personal/clearnet apps.
prune_to_allowlist() {
    u="$1"; shift
    allow=" $* "
    disabled=0

    # Query every package that exposes a LAUNCHER icon in this compartment user.
    launcher_pkgs=$(cmd package query-activities --brief --user "$u" \
        -a android.intent.action.MAIN -c android.intent.category.LAUNCHER 2>/dev/null \
        | awk '/\// { sub(/^[[:space:]]+/, ""); sub(/\/.*/, ""); print }' | sort -u)

    for pkg in $launcher_pkgs; do
        case "$allow" in
            *" $pkg "*) continue ;;
        esac
        if pm disable-user --user "$u" "$pkg" >/dev/null 2>&1; then
            disabled=$((disabled + 1))
        fi
    done
    log "Trimmed user $u to base necessities ($disabled non-essential launcher apps hidden)."
}

# Core Android UI packages every compartment keeps enabled.
BASE_CORE_APPS="org.froggerpro.launcher org.froggerpro.keyboard com.android.launcher3 com.android.settings com.android.documentsui com.google.android.documentsui com.android.inputmethod.latin org.froggerpro.ryuheart com.termux.x11"

create_dark() {
    name="${1:-Kaeru Dark}"
    # Try ephemeral secondary user first (auto-discarded on switch-out/reboot); fall back to standard secondary user.
    out=$(pm create-user --ephemeral "$name" 2>&1) || out=$(pm create-user "$name" 2>&1) || die "create-user failed: $out"
    uid=$(echo "$out" | sed -n 's/.*id \([0-9][0-9]*\).*/\1/p' | head -n 1)
    [ -n "$uid" ] || die "could not parse created user id from: $out"

    # Skip SetupWizard & harden compartment defaults inside the new user.
    settings put --user "$uid" secure user_setup_complete 1 2>/dev/null || true
    settings put --user "$uid" secure location_mode 0 2>/dev/null || true
    settings put --user "$uid" secure install_non_market_apps 0 2>/dev/null || true
    settings put --user "$uid" global wifi_scan_always_enabled 0 2>/dev/null || true
    settings put --user "$uid" global ble_scan_always_enabled 0 2>/dev/null || true

    # Provision Dark anonymity base necessities (Veil, Kaeru Browser, Tor Browser, RyuHeart, Termux:X11).
    install_compartment_apps "$uid" org.froggerpro.veil org.froggerpro.browser org.torproject.torbrowser org.torproject.android org.froggerpro.ryuheart com.termux.x11

    # Trim every non-essential / personal / clearnet launcher app out of the Dark drawer.
    prune_to_allowlist "$uid" $BASE_CORE_APPS org.froggerpro.veil org.froggerpro.browser org.torproject.torbrowser org.torproject.android

    # Track Dark compartment UID so Burn/wipe-ephemeral catches custom-named Dark users too.
    mkdir -p "$STATE_DIR" && chmod 700 "$STATE_DIR"
    grep -qx "$uid" "$DARK_USERS_FILE" 2>/dev/null || echo "$uid" >> "$DARK_USERS_FILE"
    chmod 600 "$DARK_USERS_FILE" 2>/dev/null || true

    # Pre-grant KernelSU-Next root to RyuHeart inside this compartment (no KSU Manager needed).
    grant_root_for_user "$uid" org.froggerpro.ryuheart

    log "Created Dark compartment user $uid ($name) [Veil, Kaeru Browser, Tor Browser, RyuHeart (root), Termux:X11, Files, Settings]."
    echo "USER_ID=$uid"
}

create_lab() {
    grant_root=1
    if [ "${1:-}" = "--no-root" ]; then
        grant_root=0
        shift
    fi
    name="${1:-Kaeru Lab}"
    proxy="${2:-}"
    out=$(pm create-user "$name" 2>&1) || die "create-user failed: $out"
    uid=$(echo "$out" | sed -n 's/.*id \([0-9][0-9]*\).*/\1/p' | head -n 1)
    [ -n "$uid" ] || die "could not parse created user id from: $out"

    settings put --user "$uid" secure user_setup_complete 1 2>/dev/null || true
    settings put --user "$uid" secure location_mode 0 2>/dev/null || true
    if [ -n "$proxy" ]; then
        case "$proxy" in
            *[!A-Za-z0-9._:\[\]-]*) die "invalid proxy '$proxy'" ;;
        esac
        # Android's `global http_proxy` is device-wide (affects User 0 too). Record the desired
        # Lab proxy in a per-compartment state file for PCAPdroid / Lab tools instead of clobbering User 0.
        mkdir -p "$STATE_DIR" && chmod 700 "$STATE_DIR"
        echo "$proxy" > "$STATE_DIR/lab-proxy-$uid"
        chmod 600 "$STATE_DIR/lab-proxy-$uid"
        log "Saved Lab proxy '$proxy' to $STATE_DIR/lab-proxy-$uid (not setting global http_proxy to avoid affecting User 0)."
    fi

    # Provision Lab sandbox base necessities (PCAPdroid, KaeruPrivacyAudit, Kaeru Browser, RyuHeart, Termux:X11).
    install_compartment_apps "$uid" com.emanuelef.remote_capture org.froggerpro.privacyaudit org.froggerpro.browser org.froggerpro.ryuheart com.termux.x11

    # Trim every non-essential / personal launcher app out of the Lab drawer.
    prune_to_allowlist "$uid" $BASE_CORE_APPS com.emanuelef.remote_capture org.froggerpro.privacyaudit org.froggerpro.browser

    if [ "$grant_root" = 1 ]; then
        # Pre-grant KernelSU-Next root to RyuHeart inside this compartment (pass --no-root for strict untrusted-APK isolation).
        grant_root_for_user "$uid" org.froggerpro.ryuheart
    fi

    log "Created Lab compartment user $uid ($name) [RyuHeart (root=$grant_root), PCAPdroid, KaeruPrivacyAudit, Kaeru Browser, Termux:X11, Files, Settings]."
    echo "USER_ID=$uid"
}

switch_user() {
    uid="$1"
    case "$uid" in
        ""|*[!0-9]*) die "usage: kaeru-compartment switch <user_id>" ;;
    esac
    am switch-user "$uid" || die "am switch-user $uid failed"
    log "Switched to user $uid."
}

eject_to_owner() {
    am switch-user 0 || die "am switch-user 0 failed"
    log "Ejected to primary user 0."
}

is_dark_user() {
    u="$1"; uname="$2"
    case "$uname" in "Kaeru Dark"*) return 0 ;; esac
    [ -f "$DARK_USERS_FILE" ] && grep -qx "$u" "$DARK_USERS_FILE" 2>/dev/null
}

eject_and_wipe_now() {
    uid="$1"
    valid_uid "$uid" || die "refusing to eject/wipe invalid or primary user '$uid'"
    uname=$(list_users | awk -F'|' -v id="$uid" '$1 == id { print $2; exit }')

    # Clear clipboard and tear down any ephemeral Dark artifacts if wiping a Dark container.
    # No `cmd clipboard` on this build: IClipboard.clearPrimaryClip is binder transaction 3.
    # Clear the main user's clip and the wiped user's own clip.
    for cu in 0 "$uid"; do
        service call clipboard 3 s16 android s16 kaeru i32 "$cu" i32 0 >/dev/null 2>&1 || true
    done
    if is_dark_user "$uid" "$uname"; then
        [ -x /system_ext/bin/kaeru-mode ] && {
            /system_ext/bin/kaeru-mode tor-stop >/dev/null 2>&1 || true
            /system_ext/bin/kaeru-mode dark-overlay-umount all >/dev/null 2>&1 || true
        }
        am broadcast -a com.termux.x11.ACTION_STOP -p com.termux.x11 >/dev/null 2>&1 || true
        [ -x /system_ext/bin/kaeru-glyph ] && /system_ext/bin/kaeru-glyph cue burn >/dev/null 2>&1 || true
    fi

    cur=$(am get-current-user 2>/dev/null | tr -d '\r\n')
    if [ "$cur" = "$uid" ]; then
        am switch-user 0 2>/dev/null || true
        sleep 1.5
    fi
    am stop-user -w -f "$uid" >/dev/null 2>&1 || true
    # Ephemeral users may already be removed by Android on switch-out; only fail if user still exists.
    if list_users | awk -F'|' -v id="$uid" '$1 == id { found=1 } END { exit !found }'; then
        pm remove-user "$uid" || die "pm remove-user $uid failed"
    fi
    rm -f "$STATE_DIR/lab-proxy-$uid" 2>/dev/null || true
    if [ -f "$DARK_USERS_FILE" ]; then
        grep -vx "$uid" "$DARK_USERS_FILE" > "$DARK_USERS_FILE.tmp" 2>/dev/null || true
        mv -f "$DARK_USERS_FILE.tmp" "$DARK_USERS_FILE" 2>/dev/null || true
        chmod 600 "$DARK_USERS_FILE" 2>/dev/null || true
    fi
    log "Ejected and wiped compartment user $uid ($uname)."
}

eject_wipe() {
    detach=0
    if [ "${1:-}" = "--detach" ]; then
        detach=1
        shift
    fi
    uid="${1:-}"
    if [ -z "$uid" ]; then
        uid=$(am get-current-user 2>/dev/null | tr -d '\r\n')
    fi
    valid_uid "$uid" || die "refusing to eject/wipe invalid or primary user '$uid'"

    if [ "$detach" = 1 ]; then
        # Hand off to init's kaeru_compartment_wipe service so killing the compartment's
        # cgroup cannot kill this cleanup mid-flight. Fall back to setsid only on standalone hosts.
        if grep -qs '^service kaeru_compartment_wipe ' /system_ext/etc/init/init.kaeru-security.rc; then
            mkdir -p "$STATE_DIR" && chmod 700 "$STATE_DIR"
            echo "$uid" > "$PENDING_WIPE_FILE"
            chmod 600 "$PENDING_WIPE_FILE"
            setprop ctl.start kaeru_compartment_wipe
        else
            setsid /system/bin/sh "$0" eject-wipe "$uid" </dev/null >/dev/null 2>&1 &
        fi
        log "Eject & wipe scheduled for user $uid."
        return 0
    fi
    eject_and_wipe_now "$uid"
}

wipe_pending() {
    [ -f "$PENDING_WIPE_FILE" ] || return 0
    uid=$(cat "$PENDING_WIPE_FILE" 2>/dev/null | tr -d '\r\n')
    rm -f "$PENDING_WIPE_FILE"
    valid_uid "$uid" || return 0
    eject_and_wipe_now "$uid"
}

wipe_user() {
    eject_and_wipe_now "$1"
}

wipe_ephemeral() {
    wiped=0
    while IFS='|' read -r uid uname flags running; do
        [ -n "$uid" ] || continue
        [ "$uid" = "0" ] && continue
        if is_dark_user "$uid" "$uname"; then
            wipe_user "$uid" >/dev/null 2>&1 && wiped=$((wiped + 1)) || true
        fi
    done <<EOF
$(list_users)
EOF
    log "Wiped $wiped Dark compartment(s)."
}

# Duress: remove every user and profile except the system user 0 at once (Private Space, Lab and
# Dark compartments, work profiles). Removing a user destroys its storage keys, so its data is
# unrecoverable. No per-user cleanup here; the duress burn handles Tor, X11 and the clipboard.
wipe_all() {
    ids=$(list_users | awk -F'|' '$1 != "" && $1 != "0" { print $1 }')
    if [ -z "$ids" ]; then
        log "No compartments or profiles to remove."
        return 0
    fi
    # The current user can't be removed; duress may fire on a compartment's lock screen.
    cur=$(am get-current-user 2>/dev/null | tr -d '\r\n')
    if [ -n "$cur" ] && [ "$cur" != 0 ]; then
        am switch-user 0 >/dev/null 2>&1 || true
    fi
    for uid in $ids; do
        # --set-ephemeral-if-in-use: if Android still refuses, the user is removed at the next
        # stop or reboot instead.
        { pm remove-user "$uid" >/dev/null 2>&1 \
            || pm remove-user --set-ephemeral-if-in-use "$uid" >/dev/null 2>&1; } &
    done
    wait
    rm -f "$STATE_DIR"/lab-proxy-* "$DARK_USERS_FILE" "$PENDING_WIPE_FILE" 2>/dev/null || true
    left=$(list_users | awk -F'|' '$1 != "" && $1 != "0" { print $1 }')
    if [ -n "$left" ]; then
        log "WARNING: still present (removed on next reboot if marked ephemeral): $left"
        return 1
    fi
    log "Removed every compartment and profile: $(echo $ids)"
}

require_root
cmd="${1:-list}"
shift || true
case "$cmd" in
    list|status)    list_users ;;
    create-dark)    create_dark "$@" ;;
    create-lab)     create_lab "$@" ;;
    grant-root)     grant_root_for_user "$@" ;;
    switch)         switch_user "$@" ;;
    eject)          eject_to_owner ;;
    eject-wipe)     eject_wipe "$@" ;;
    wipe-pending)   wipe_pending ;;
    wipe-all)       wipe_all ;;
    wipe|remove)    wipe_user "$@" ;;
    wipe-ephemeral) wipe_ephemeral ;;
    *)              die "usage: kaeru-compartment <list|create-dark [name]|create-lab [--no-root] [name] [proxy]|grant-root <id> [pkg]|switch <id>|eject|eject-wipe [--detach] [id]|wipe <id>|wipe-ephemeral|wipe-all>" ;;
esac
