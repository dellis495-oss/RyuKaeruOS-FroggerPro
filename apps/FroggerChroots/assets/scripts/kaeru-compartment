#!/system/bin/sh
# SPDX-License-Identifier: GPL-3.0-only
# Ryū KaeruOS Qubes-style Android compartment manager (/system_ext/bin/kaeru-compartment).
#
# Uses Android's multi-user UID and storage boundary to isolate untrusted or sensitive
# activities from user 0 (Personal). Each compartment is trimmed strictly to base
# necessities (minimal attack surface, no personal apps) and pre-grants KernelSU-Next
# root to Kaeru Chroots (org.froggerpro.chroots) for that user's UID so chroots and
# Dark/Lab OPSEC controls work immediately without exposing KernelSU Manager inside
# the isolated compartment.
#
#   - Dark compartment : ephemeral secondary user (Tor Browser, Orbot, Kaeru Chroots w/ root,
#                        Termux:X11, Files, Settings; clearnet browsers & personal apps hidden)
#   - Lab compartment  : isolated secondary user for analyzing untrusted APKs with optional
#                        proxy (Kaeru Chroots w/ root, PCAPdroid, App Manager, Cromite,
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

# Pre-grant KernelSU-Next root to a package (default: org.froggerpro.chroots) in user <uid>.
grant_root_for_user() {
    u="$1"
    pkg="${2:-org.froggerpro.chroots}"
    case "$u" in
        ""|*[!0-9]*) die "usage: kaeru-compartment grant-root <user_id> [pkg]" ;;
    esac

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
BASE_CORE_APPS="com.android.launcher3 com.android.settings com.android.documentsui com.google.android.documentsui com.android.inputmethod.latin org.froggerpro.chroots com.termux.x11"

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

    # Provision Dark anonymity base necessities (Tor Browser, Orbot, Kaeru Chroots, Termux:X11).
    install_compartment_apps "$uid" org.torproject.torbrowser org.torproject.android org.froggerpro.chroots com.termux.x11

    # Trim every non-essential / personal / clearnet launcher app out of the Dark drawer.
    prune_to_allowlist "$uid" $BASE_CORE_APPS org.torproject.torbrowser org.torproject.android

    # Pre-grant KernelSU-Next root to Kaeru Chroots inside this compartment (no KSU Manager needed).
    grant_root_for_user "$uid" org.froggerpro.chroots

    log "Created Dark compartment user $uid ($name) [Tor Browser, Orbot, Kaeru Chroots (root), Termux:X11, Files, Settings]."
    echo "USER_ID=$uid"
}

create_lab() {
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
        settings put --user "$uid" global http_proxy "$proxy" 2>/dev/null || true
    fi

    # Provision Lab sandbox base necessities (PCAPdroid, App Manager, Cromite, Kaeru Chroots, Termux:X11).
    install_compartment_apps "$uid" com.emanuelef.remote_capture io.github.muntashirakon.AppManager org.cromite.cromite org.froggerpro.chroots com.termux.x11

    # Trim every non-essential / personal launcher app out of the Lab drawer.
    prune_to_allowlist "$uid" $BASE_CORE_APPS com.emanuelef.remote_capture io.github.muntashirakon.AppManager org.cromite.cromite

    # Pre-grant KernelSU-Next root to Kaeru Chroots inside this compartment.
    grant_root_for_user "$uid" org.froggerpro.chroots

    log "Created Lab compartment user $uid ($name) [Kaeru Chroots (root), PCAPdroid, App Manager, Cromite, Termux:X11, Files, Settings]."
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

eject_and_wipe_now() {
    uid="$1"
    valid_uid "$uid" || die "refusing to eject/wipe invalid or primary user '$uid'"
    uname=$(list_users | awk -F'|' -v id="$uid" '$1 == id { print $2; exit }')

    # Clear clipboard and tear down any ephemeral Dark artifacts if wiping a Dark container.
    cmd clipboard set "" 2>/dev/null || service call clipboard 2 i32 0 >/dev/null 2>&1 || true
    case "$uname" in
        "Kaeru Dark"*)
            [ -x /system_ext/bin/kaeru-mode ] && {
                /system_ext/bin/kaeru-mode tor-stop >/dev/null 2>&1 || true
                /system_ext/bin/kaeru-mode dark-overlay-umount all >/dev/null 2>&1 || true
            }
            am broadcast -a com.termux.x11.ACTION_STOP -p com.termux.x11 >/dev/null 2>&1 || true
            [ -x /system_ext/bin/kaeru-glyph ] && /system_ext/bin/kaeru-glyph cue burn >/dev/null 2>&1 || true
            ;;
    esac

    cur=$(am get-current-user 2>/dev/null | tr -d '\r\n')
    if [ "$cur" = "$uid" ]; then
        am switch-user 0 2>/dev/null || true
        sleep 1.5
    fi
    am stop-user -w -f "$uid" >/dev/null 2>&1 || true
    pm remove-user "$uid" || die "pm remove-user $uid failed"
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
        # Detach so killing the compartment's own processes cannot interrupt pm remove-user.
        setsid /system/bin/sh "$0" eject-wipe "$uid" </dev/null >/dev/null 2>&1 &
        log "Eject & wipe scheduled for user $uid."
        return 0
    fi
    eject_and_wipe_now "$uid"
}

wipe_user() {
    eject_and_wipe_now "$1"
}

wipe_ephemeral() {
    wiped=0
    for line in $(list_users | tr ' ' '_'); do
        uid=$(echo "$line" | cut -d'|' -f1)
        uname=$(echo "$line" | cut -d'|' -f2 | tr '_' ' ')
        [ "$uid" = "0" ] && continue
        case "$uname" in
            "Kaeru Dark"*)
                wipe_user "$uid" >/dev/null 2>&1 && wiped=$((wiped + 1)) || true
                ;;
        esac
    done
    log "Wiped $wiped Dark compartment(s)."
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
    wipe|remove)    wipe_user "$@" ;;
    wipe-ephemeral) wipe_ephemeral ;;
    *)              die "usage: kaeru-compartment <list|create-dark [name]|create-lab [name] [proxy]|grant-root <id> [pkg]|switch <id>|eject|eject-wipe [--detach] [id]|wipe <id>|wipe-ephemeral>" ;;
esac
