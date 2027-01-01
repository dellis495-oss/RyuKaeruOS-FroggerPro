#!/system/bin/sh
# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: GPL-3.0-only
# Ryū KaeruOS system-wide security posture & isolation controller (/system_ext/bin/kaeru-mode).
#
# Coordinates OS-level modes across Android settings, SELinux, kernel sysctls, iptables
# firewall guards, radios, RAM-backed ephemeral workspaces, amnesic overlayfs chroots,
# external RF adapters, and USB ConfigFS gadgets.
#
# Usage (as root):
#   kaeru-mode status
#   kaeru-mode selinux-guard [seconds]   (service: re-enforce unauthorized Permissive)
#   kaeru-mode usb-autoload [seconds]    (service: load drivers for plugged-in USB adapters)
#   kaeru-mode usb-autoload-set on|off|auto
#   kaeru-mode usb-autoload-check [modalias...]   (read-only: which driver each device would get)
#   kaeru-mode set <ops|dark|hardened|lab|rf> [--unmount-chroots]
#   kaeru-mode tor-start <kali|blackarch|alpine|parrot>
#   kaeru-mode tor-stop
#   kaeru-mode tor-newnym
#   kaeru-mode tor-guard <on|off>
#   kaeru-mode airgap <on|off>
#   kaeru-mode net-compat <status|refresh|dns-restore|dark-ims|hardened-ims> [on|off]
#   kaeru-mode dark-overlay-mount <kali|blackarch|alpine|parrot>
#   kaeru-mode dark-overlay-enter <kali|blackarch|alpine|parrot> [cmd...]
#   kaeru-mode dark-overlay-umount [kali|blackarch|alpine|parrot|all]
#   kaeru-mode rf-monitor <iface> <on|off>
#   kaeru-mode rf-mac <iface>
#   kaeru-mode usb-status
#   kaeru-mode usb-gadget <default|rndis|ecm|hid|mass_storage> [iso_path]
#   kaeru-mode burn
#   kaeru-mode boot-init
#   kaeru-mode intrusion <start|stop|status>

STATE_DIR="/data/local/kaeru"
MODE_FILE="$STATE_DIR/mode"
GUARD_FILE="$STATE_DIR/guard"
DARK_TMP="$STATE_DIR/dark-tmp"
DARK_OVL="$STATE_DIR/dark-overlay"
LAB_DIR="/storage/emulated/0/Download/kaeru-lab"
CHROOT_SCRIPTS="/system_ext/bin"
[ -f "$CHROOT_SCRIPTS/ba-common.sh" ] || CHROOT_SCRIPTS="/data/local/chroots"

log() { echo "[kaeru-mode] $*"; }
die() { echo "[kaeru-mode] ERROR: $*" >&2; exit 1; }

require_root() {
    [ "$(id -u)" = 0 ] || die "run as root (su -c kaeru-mode ...)"
}

ensure_global_ns() {
    [ -n "$KAERU_GLOBAL_NS" ] && return 0
    if [ "$(readlink /proc/self/ns/mnt 2>/dev/null)" != "$(readlink /proc/1/ns/mnt 2>/dev/null)" ]; then
        if command -v nsenter >/dev/null 2>&1; then
            KAERU_GLOBAL_NS=1 exec nsenter -t 1 -m -- /system/bin/sh "$0" "$@"
        fi
    fi
    KAERU_GLOBAL_NS=1
    export KAERU_GLOBAL_NS
}

is_mounted() {
    awk -v m="$1" '$2 == m { found = 1 } END { exit !found }' /proc/mounts
}

# Validate simple interface names (e.g. wlan1, wlan1mon, rndis0).
valid_iface() {
    case "$1" in
        ""|*[!A-Za-z0-9._-]*) return 1 ;;
        *) return 0 ;;
    esac
}

# Apply baseline kernel security sysctls (safe for Android + Qualcomm HALs).
# Any key that is missing or cannot be set is recorded in $STATE_DIR/sysctl-failed and shown by
# `kaeru-mode status`, so a hardening knob never silently does nothing.
# Not here: kernel.yama.ptrace_scope (YAMA is not built: it reorders CONFIG_LSM ahead of SELinux on
# GKI 6.6, see FroggerPro.config notes).
#   dev.tty.legacy_tiocsti=0       no TIOCSTI keystroke injection from a chroot shell into the parent tty
#   vm.unprivileged_userfaultfd=0  ART's userfaultfd GC uses UFFD_USER_MODE_ONLY, which stays allowed
#   kernel.kexec_load_disabled=1   one-way; Android never kexecs
#   kernel.unprivileged_bpf_disabled=1  one-way (stronger than 2)
#   net.core.bpf_jit_harden=2      blinds BPF JIT constants for all users (mitigates JIT spraying)
#   kernel.io_uring_disabled=2     disables io_uring system-wide (major kernel LPE attack surface)
#   kernel.perf_event_paranoid=3   blocks unprivileged perf_event side-channels
#   vm.mmap_rnd_bits=24            max ASLR mmap entropy on ARM64 VA_BITS=39 (compat max: 16)
#   net.ipv4.conf.*.rp_filter=2    loose, never 1: with a VPN on, strict drops every answer to the VPN app's
#                                  own connections outside its tunnel, so no VPN or Tor app can connect
#   fs.protected_fifos/regular=2   blocks FIFO/file spoofing in world-writable sticky dirs
apply_baseline_sysctls() {
    failed=""
    na=""
    for kv in \
        "kernel.kptr_restrict=2" \
        "kernel.dmesg_restrict=1" \
        "kernel.unprivileged_bpf_disabled=1" \
        "net.core.bpf_jit_harden=2" \
        "kernel.io_uring_disabled=2" \
        "kernel.perf_event_paranoid=3" \
        "kernel.kexec_load_disabled=1" \
        "dev.tty.legacy_tiocsti=0" \
        "vm.unprivileged_userfaultfd=0" \
        "vm.mmap_rnd_bits=24" \
        "vm.mmap_rnd_compat_bits=16" \
        "fs.protected_fifos=2" \
        "fs.protected_regular=2" \
        "fs.protected_hardlinks=1" \
        "fs.protected_symlinks=1" \
        "net.ipv4.tcp_syncookies=1" \
        "net.ipv4.tcp_rfc1337=1" \
        "net.ipv4.conf.all.rp_filter=2" \
        "net.ipv4.conf.default.rp_filter=2" \
        "net.ipv4.conf.all.accept_redirects=0" \
        "net.ipv4.conf.default.accept_redirects=0" \
        "net.ipv4.conf.all.send_redirects=0" \
        "net.ipv4.conf.default.send_redirects=0" \
        "net.ipv4.conf.all.accept_source_route=0" \
        "net.ipv4.conf.default.accept_source_route=0" \
        "net.ipv4.icmp_echo_ignore_broadcasts=1" \
        "net.ipv4.icmp_ignore_bogus_error_responses=1" \
        "net.ipv6.conf.all.accept_redirects=0" \
        "net.ipv6.conf.default.accept_redirects=0" \
        "net.ipv6.conf.all.accept_source_route=0" \
        "net.ipv6.conf.default.accept_source_route=0"
    do
        k=${kv%%=*}
        v=${kv#*=}
        p="/proc/sys/$(echo "$k" | tr '.' '/')"
        if [ ! -e "$p" ]; then
            # No kexec in the kernel at all (no /sys/kernel/kexec_loaded either) is stronger than
            # kexec_load_disabled=1, so it is not a failure; it is listed as sysctl_na instead.
            if [ "$k" = kernel.kexec_load_disabled ] && [ ! -e /sys/kernel/kexec_loaded ]; then
                na="$na $k(kexec not built)"
                continue
            fi
            if [ "$k" = net.ipv4.tcp_syncookies ]; then
                na="$na $k(CONFIG_SYN_COOKIES not built)"
                continue
            fi
            failed="$failed $k(absent)"
            continue
        fi
        # One-way knobs refuse a rewrite once set; already at the wanted value is success.
        cur=$(cat "$p" 2>/dev/null)
        [ "$cur" = "$v" ] && continue
        # Higher is stronger for these: never lower a value the kernel or init already raised.
        case "$k" in
            vm.mmap_rnd_*|kernel.perf_event_paranoid)
                [ "$cur" -ge "$v" ] 2>/dev/null && continue ;;
        esac
        echo "$v" > "$p" 2>/dev/null
        [ "$(cat "$p" 2>/dev/null)" = "$v" ] || failed="$failed $k"
    done
    # IPv6 reads accept_redirects per interface only: "all" is ignored and "default" covers just
    # interfaces created later, so wlan0 and the modem links need it written directly.
    for p in /proc/sys/net/ipv6/conf/*/accept_redirects; do
        [ -e "$p" ] && echo 0 > "$p" 2>/dev/null
    done
    mkdir -p "$STATE_DIR" 2>/dev/null
    echo "${failed# }" > "$STATE_DIR/sysctl-failed" 2>/dev/null || true
    echo "${na# }" > "$STATE_DIR/sysctl-na" 2>/dev/null || true
}

# ---- Per-app Network, Sensor/Clipboard & Exploit Protection Sandbox ----
APP_NET_BLOCK_FILE="$STATE_DIR/net-blocked-apps"
EXPLOIT_PROT_LIST="/data/system/kaeru_exploit_prot.list"
APP_SANDBOX_OPS="CAMERA RECORD_AUDIO BODY_SENSORS ACTIVITY_RECOGNITION FINE_LOCATION COARSE_LOCATION READ_CLIPBOARD"

valid_pkg() {
    case "$1" in
        ""|*..*|*[!A-Za-z0-9._]*) return 1 ;;
        *.*) return 0 ;;
        *) return 1 ;;
    esac
}

pkg_uid() {
    awk -v p="$1" '$1==p {print $2; exit}' /data/system/packages.list 2>/dev/null
}

app_sandbox_apply_uid_net() {
    uid="$1"; action="$2"
    [ -n "$uid" ] || return 1
    for bin in iptables ip6tables; do
        command -v "$bin" >/dev/null 2>&1 || continue
        "$bin" -w -N KAERU_APP_NET_BLOCK 2>/dev/null || true
        "$bin" -w -C OUTPUT -j KAERU_APP_NET_BLOCK 2>/dev/null || "$bin" -w -I OUTPUT 1 -j KAERU_APP_NET_BLOCK 2>/dev/null || true
        while "$bin" -w -D KAERU_APP_NET_BLOCK -m owner --uid-owner "$uid" -j REJECT 2>/dev/null; do :; done
        if [ "$action" = "block" ]; then
            "$bin" -w -A KAERU_APP_NET_BLOCK -m owner --uid-owner "$uid" -j REJECT 2>/dev/null || true
        fi
    done
}

app_sandbox_reapply_net() {
    [ -f "$APP_NET_BLOCK_FILE" ] || return 0
    while IFS= read -r pkg; do
        valid_pkg "$pkg" || continue
        uid=$(pkg_uid "$pkg")
        [ -n "$uid" ] && app_sandbox_apply_uid_net "$uid" block
    done < "$APP_NET_BLOCK_FILE"
}

app_sandbox_net() {
    pkg="$1"; action="$2"
    valid_pkg "$pkg" || die "invalid package '$pkg'"
    uid=$(pkg_uid "$pkg")
    [ -n "$uid" ] || die "cannot resolve UID for '$pkg'"
    mkdir -p "$STATE_DIR"
    touch "$APP_NET_BLOCK_FILE" && chmod 600 "$APP_NET_BLOCK_FILE"
    tmp=$(mktemp "$APP_NET_BLOCK_FILE.XXXXXX") || die "cannot create temp file"
    chmod 600 "$tmp"
    grep -Fxv "$pkg" "$APP_NET_BLOCK_FILE" > "$tmp" 2>/dev/null || true
    case "$action" in
        block|off|1)
            echo "$pkg" >> "$tmp"
            mv -f "$tmp" "$APP_NET_BLOCK_FILE" || { rm -f "$tmp"; die "cannot update $APP_NET_BLOCK_FILE"; }
            app_sandbox_apply_uid_net "$uid" block
            log "Blocked network for $pkg (uid=$uid)."
            ;;
        allow|on|0)
            mv -f "$tmp" "$APP_NET_BLOCK_FILE" || { rm -f "$tmp"; die "cannot update $APP_NET_BLOCK_FILE"; }
            app_sandbox_apply_uid_net "$uid" allow
            log "Restored network for $pkg (uid=$uid)."
            ;;
        *)
            rm -f "$tmp"
            die "usage: kaeru-mode app-sandbox net <pkg> <block|allow>"
            ;;
    esac
}

app_sandbox_sensors() {
    pkg="$1"; action="$2"
    valid_pkg "$pkg" || die "invalid package '$pkg'"
    case "$action" in
        block|off|1) mode="ignore" ;;
        allow|on|0)  mode="allow" ;;
        *) die "usage: kaeru-mode app-sandbox sensors <pkg> <block|allow>" ;;
    esac
    for op in $APP_SANDBOX_OPS; do
        cmd appops set "$pkg" "$op" "$mode" >/dev/null 2>&1 || true
    done
    log "Set sensors/clipboard/location for $pkg -> $mode."
}

app_sandbox_status() {
    pkg="$1"
    valid_pkg "$pkg" || die "invalid package '$pkg'"
    net_blk=0
    [ -f "$APP_NET_BLOCK_FILE" ] && grep -Fxq "$pkg" "$APP_NET_BLOCK_FILE" 2>/dev/null && net_blk=1
    sens_blk=0
    cam_op=$(cmd appops get "$pkg" CAMERA 2>/dev/null || true)
    case "$cam_op" in *ignore*) sens_blk=1 ;; esac
    ov=""
    if [ -f "$EXPLOIT_PROT_LIST" ]; then
        ov=$(awk -v p="$pkg" '$1==p { $1=""; sub(/^ +/, ""); print; exit }' "$EXPLOIT_PROT_LIST" 2>/dev/null || true)
    fi
    echo "package=$pkg"
    echo "net_blocked=$net_blk"
    echo "sensors_blocked=$sens_blk"
    echo "exploit_override=$ov"
}

exploit_prot_app() {
    pkg="${1:-}"; opt="${2:-}"
    valid_pkg "$pkg" || die "usage: kaeru-mode exploit-prot app <pkg> <jit-off|jit-on|dcl-strict|dcl-normal|clear>"
    tmp=$(mktemp "${EXPLOIT_PROT_LIST}.XXXXXX") || die "cannot create temp file"
    chmod 644 "$tmp"
    cur=""
    if [ -f "$EXPLOIT_PROT_LIST" ]; then
        cur=$(awk -v p="$pkg" '$1==p { $1=""; sub(/^ +/, ""); print; exit }' "$EXPLOIT_PROT_LIST" 2>/dev/null || true)
        awk -v p="$pkg" '$1!=p' "$EXPLOIT_PROT_LIST" > "$tmp" 2>/dev/null || true
    fi
    jit=""; dcl=""
    for tok in $cur; do
        case "$tok" in
            jit=*) jit="$tok" ;;
            dcl=*) dcl="$tok" ;;
        esac
    done
    case "$opt" in
        jit-off)    jit="jit=off" ;;
        jit-on)     jit="jit=on" ;;
        dcl-strict) dcl="dcl=strict" ;;
        dcl-normal) dcl="dcl=normal" ;;
        clear)      jit=""; dcl="" ;;
        *) rm -f "$tmp"; die "usage: kaeru-mode exploit-prot app <pkg> <jit-off|jit-on|dcl-strict|dcl-normal|clear>" ;;
    esac
    merged="${jit}${jit:+${dcl:+ }}${dcl}"
    [ -n "$merged" ] && echo "$pkg $merged" >> "$tmp"
    mv -f "$tmp" "$EXPLOIT_PROT_LIST" || { rm -f "$tmp"; die "cannot update $EXPLOIT_PROT_LIST"; }
    log "Per-app exploit protection for $pkg: ${merged:-<default>} (takes effect on next app launch)."
}

# Remove all kaeru-mode managed iptables/ip6tables jump rules and chains.
fw_clear_all() {
    for bin in iptables ip6tables; do
        command -v "$bin" >/dev/null 2>&1 || continue
        for chain in KAERU_HARDENED_IN KAERU_DARK_OUT KAERU_AIRGAP_OUT KAERU_AIRGAP_IN; do
            while "$bin" -w -D INPUT -j "$chain" 2>/dev/null; do :; done
            while "$bin" -w -D OUTPUT -j "$chain" 2>/dev/null; do :; done
            "$bin" -w -F "$chain" 2>/dev/null || true
            "$bin" -w -X "$chain" 2>/dev/null || true
        done
        while "$bin" -w -D FORWARD -j KAERU_NO_FWD 2>/dev/null; do :; done
        "$bin" -w -F KAERU_NO_FWD 2>/dev/null || true
        "$bin" -w -X KAERU_NO_FWD 2>/dev/null || true
    done
    # Also drop a hold left behind by a guard change that was killed halfway.
    [ "$FW_HOLDING" = 1 ] || fw_hold off
    mkdir -p "$STATE_DIR"
    echo "off" > "$GUARD_FILE"
}

# Temporary block of everything that leaves the phone, its own traffic and routed traffic alike
# (loopback stays open), held while the Dark or Lab guard is rebuilt. Without it, a change let
# packets out on the clear network between the clear and the last new rule.
FW_HOLDING=0
fw_hold() {
    local hold_rc=0
    for bin in iptables ip6tables; do
        command -v "$bin" >/dev/null 2>&1 || continue
        if [ "$1" = on ]; then
            # A hold left by an interrupted change may be all that blocks now: never empty it.
            if ! fw_hold_filled "$bin"; then
                "$bin" -w -N KAERU_HOLD 2>/dev/null || true
                "$bin" -w -F KAERU_HOLD
                "$bin" -w -A KAERU_HOLD -o lo -j RETURN
                "$bin" -w -A KAERU_HOLD -j DROP
            fi
            for hook in OUTPUT FORWARD; do
                fw_hold_first "$bin" "$hook" || "$bin" -w -I "$hook" 1 -j KAERU_HOLD
                fw_hold_filled "$bin" && fw_hold_first "$bin" "$hook" || hold_rc=1
            done
        else
            for hook in OUTPUT FORWARD; do
                while "$bin" -w -D "$hook" -j KAERU_HOLD 2>/dev/null; do :; done
            done
            "$bin" -w -F KAERU_HOLD 2>/dev/null || true
            "$bin" -w -X KAERU_HOLD 2>/dev/null || true
        fi
    done
    if [ "$1" = on ]; then FW_HOLDING=1; else FW_HOLDING=0; fi
    return "$hold_rc"
}

fw_hold_filled() {
    [ "$("$1" -w -S KAERU_HOLD 2>/dev/null | tail -n 1)" = "-A KAERU_HOLD -j DROP" ]
}

# The per-app block only ever blocks, so it may sit in front.
fw_hold_first() {
    [ "$("$1" -w -S "$2" 2>/dev/null | grep '^-A ' | grep -vxF -e "-A $2 -j KAERU_APP_NET_BLOCK" | head -n 1)" = "-A $2 -j KAERU_HOLD" ]
}

# Take the hold before the old rules are cleared. If it cannot be installed, a guard that still
# stands must not be touched: fail instead.
fw_swap_begin() {
    fw_hold on && return 0
    log "ERROR: could not block traffic for the firewall change." >&2
    if guard_rules_active dark_tor || guard_rules_active lab_airgap; then
        log "The current firewall stays as it is." >&2
        fw_hold off
        return 1
    fi
}

# Block routed traffic (hotspot and USB-tethering clients, virtual machines). It passes FORWARD,
# never OUTPUT, so the Dark and Lab guards did not see it.
fw_block_forward() {
    for bin in iptables ip6tables; do
        command -v "$bin" >/dev/null 2>&1 || continue
        "$bin" -w -N KAERU_NO_FWD 2>/dev/null || true
        "$bin" -w -F KAERU_NO_FWD
        "$bin" -w -A KAERU_NO_FWD -j DROP
        "$bin" -w -I FORWARD 1 -j KAERU_NO_FWD ||
            log "WARNING: $bin could not block tethered traffic." >&2
    done
}

# --- Network compatibility switches (each is on unless its property is set to 0) -------------
#   persist.kaeru.netc_dns_restore   Legacy setting from builds that snapshotted Private DNS.
#   persist.kaeru.netc_dark_ims      Dark keeps IPv6 router/neighbour discovery, DHCPv6 and the
#                                    carrier voice (IMS) network open, so calls and SMS still work.
#   persist.kaeru.netc_hardened_ims  Hardened accepts inbound traffic on the carrier voice (IMS)
#                                    network, so incoming calls still work.
# The IMS exemptions match the IMS network's interface, never a UID: the phone process also makes
# ordinary internet requests, which must stay behind the Dark kill-switch.
NETC_KEYS="netc_dns_restore netc_dark_ims netc_hardened_ims"
DNS_SAVED="$STATE_DIR/dns.saved"

netc_on() {
    v=$(getprop "persist.kaeru.$1" 2>/dev/null)
    [ "${v:-1}" != 0 ]
}

# Interfaces of connected networks that carry the IMS capability (VoLTE / SMS over IMS), including
# their stacked 464xlat interfaces. Read when a guard is applied: if the IMS network reconnects
# while a guard is on, run `kaeru-mode net-compat refresh`.
ims_ifaces() {
    dumpsys connectivity 2>/dev/null \
        | grep -E '^ *NetworkAgentInfo\{' \
        | grep -E '(Capabilities: |&)IMS(&| )' \
        | grep -oE 'InterfaceName: [A-Za-z0-9._-]+' \
        | sed 's/^InterfaceName: //' | sort -u \
        | while read -r i; do valid_iface "$i" && echo "$i"; done
}

dns_set_host() {
    case "$1" in
        ""|null) settings delete global private_dns_specifier ;;
        *) settings put global private_dns_specifier "$1" ;;
    esac
}

dns_restore() {
    local m h current_mode current_host
    [ -f "$DNS_SAVED" ] || return 0
    m=$(sed -n 's/^mode=//p' "$DNS_SAVED")
    h=$(sed -n 's/^host=//p' "$DNS_SAVED")
    case "$m" in
        off|opportunistic|hostname|""|null) ;;
        *) log "WARNING: invalid saved Private DNS mode."; return 1 ;;
    esac
    case "$h" in
        *[!A-Za-z0-9.-]*) log "WARNING: invalid saved Private DNS host."; return 1 ;;
    esac
    # Only undo the old Hardened override. Preserve Private DNS changes the user made since.
    current_mode=$(settings get global private_dns_mode 2>/dev/null) || return 1
    current_host=$(settings get global private_dns_specifier 2>/dev/null) || return 1
    if [ "$current_mode" != hostname ] || [ "$current_host" != dns.quad9.net ] || [ "$m" = hostname ]; then
        rm -f "$DNS_SAVED"
        return $?
    fi
    if ! (
        case "$m" in
            ""|null) settings delete global private_dns_mode ;;
            *) settings put global private_dns_mode "$m" ;;
        esac
    ) >/dev/null 2>&1; then
        log "WARNING: could not restore Private DNS. Keeping the saved settings for retry."
        return 1
    fi
    # The old strict provider is inactive once the mode is restored.
    dns_set_host "$h" >/dev/null 2>&1 || log "WARNING: could not restore the inactive Private DNS hostname."
    rm -f "$DNS_SAVED" || return 1
    log "Private DNS restored to its state before Hardened/Dark (mode=${m:-default})."
}

# Re-apply the active firewall guard so switch changes (or a reconnected IMS network) take effect.
net_compat_refresh() {
    g=$(cat "$GUARD_FILE" 2>/dev/null)
    case "$g" in
        dark_tor) fw_tor_guard on ;;
        hardened) fw_hardened_on ;;
        *) log "No Hardened/Dark guard active; switches apply on the next mode switch." ;;
    esac
}

# Inbound unsolicited-connection drop (keeps loopback + established).
# Called by Hardened mode, Dark mode, and Dark+Tor kill-switch.
# $1: IMS interfaces to exempt. The caller looks them up before it clears the old rules, because
# the lookup takes long enough to leave the phone open.
fw_hardened_in_apply() {
    ims_in="$1"
    for bin in iptables ip6tables; do
        command -v "$bin" >/dev/null 2>&1 || continue
        "$bin" -w -N KAERU_HARDENED_IN 2>/dev/null || true
        "$bin" -w -F KAERU_HARDENED_IN
        "$bin" -w -A KAERU_HARDENED_IN -i lo -j RETURN
        "$bin" -w -A KAERU_HARDENED_IN -m conntrack --ctstate ESTABLISHED,RELATED -j RETURN 2>/dev/null || \
            "$bin" -w -A KAERU_HARDENED_IN -m state --state ESTABLISHED,RELATED -j RETURN 2>/dev/null || true
        if [ "$bin" = ip6tables ]; then
            "$bin" -w -A KAERU_HARDENED_IN -p ipv6-icmp -j RETURN
        else
            "$bin" -w -A KAERU_HARDENED_IN -p udp --sport 67 --dport 68 -j RETURN
        fi
        for i in $ims_in; do
            "$bin" -w -A KAERU_HARDENED_IN -i "$i" -j RETURN
        done
        "$bin" -w -A KAERU_HARDENED_IN -j DROP
        "$bin" -w -I INPUT 1 -j KAERU_HARDENED_IN
    done
}

# Require a first-position jump and a terminal deny in both address families before
# recording a guard as active. Netd may recreate filter chains after boot.
guard_chain_active() {
    local binary="$1" hook="$2" chain="$3" rules
    rules=$("$binary" -w -S "$hook" 2>/dev/null) || return 1
    # These two only ever block, so one of them sitting in front does not weaken the guard.
    rules=$(printf '%s\n' "$rules" | grep -vE '^-A OUTPUT -j KAERU_(APP_NET_BLOCK|HOLD)$')
    [ "$(printf '%s\n' "$rules" | sed -n '/^-A /{p;q;}')" = "-A $hook -j $chain" ] || return 1
    rules=$("$binary" -w -S "$chain" 2>/dev/null) || return 1
    case "$(printf '%s\n' "$rules" | tail -n 1)" in
        "-A $chain -j DROP"|"-A $chain -j REJECT --reject-with "*) return 0 ;;
        *) return 1 ;;
    esac
}

guard_rules_active() {
    local binary
    for binary in iptables ip6tables; do
        case "$1" in
            hardened) guard_chain_active "$binary" INPUT KAERU_HARDENED_IN || return 1 ;;
            dark_tor)
                guard_chain_active "$binary" INPUT KAERU_HARDENED_IN &&
                    guard_chain_active "$binary" OUTPUT KAERU_DARK_OUT || return 1
                ;;
            lab_airgap)
                guard_chain_active "$binary" INPUT KAERU_AIRGAP_IN &&
                    guard_chain_active "$binary" OUTPUT KAERU_AIRGAP_OUT || return 1
                ;;
            *) return 1 ;;
        esac
    done
}

restore_posture_guard() {
    case "$(cat "$MODE_FILE" 2>/dev/null)" in
        hardened) fw_hardened_on ;;
        dark) fw_tor_guard on ;;
        *) fw_clear_all ;;
    esac
}

# Inbound unsolicited-connection drop for Hardened mode (keeps loopback + established).
fw_hardened_on() {
    local ims=""
    netc_on netc_hardened_ims && ims=$(ims_ifaces)
    fw_clear_all
    fw_hardened_in_apply "$ims"
    if ! guard_rules_active hardened; then
        log "ERROR: Hardened inbound guard did not install in both address families." >&2
        return 1
    fi
    echo "hardened" > "$GUARD_FILE"
}

# Apps whose bundled Tor may pass the kill-switch while it runs.
TOR_APP_PKGS="org.froggerpro.veil org.torproject.android org.torproject.torbrowser org.torproject.torbrowser_alpha \
org.torproject.vpn org.onionshare.android org.briarproject.briar.android"

# An app picks its own process name, so "tor" or "libtor.so" alone proves nothing: accept an app
# UID only if it belongs to a package above. UIDs below 10000 are the chroot's Tor user, which an
# app cannot run as.
tor_uid_trusted() {
    local appid=$(( $1 % 100000 )) pkg
    [ "$appid" -ge 10000 ] || return 0
    for pkg in $TOR_APP_PKGS; do
        [ "$(pkg_uid "$pkg")" = "$appid" ] && return 0
    done
    return 1
}

# Detect the UIDs running tor (inside chroot, Veil, Orbot, or Tor Browser across all users).
detect_tor_uids() {
    uids=""
    for pid in $(pgrep -x tor 2>/dev/null) $(pgrep -f libtor\.so 2>/dev/null); do
        u=$(awk '/^Uid:/ { print $2; exit }' "/proc/$pid/status" 2>/dev/null)
        [ -n "$u" ] && tor_uid_trusted "$u" && uids="$uids $u"
    done
    # Allow Veil, Orbot and Tor Browser UIDs across user 0 and any active Dark compartment users.
    user_ids=$(pm list users 2>/dev/null | sed -n 's/^[[:space:]]*UserInfo{\([0-9]*\):.*/\1/p')
    [ -n "$user_ids" ] || user_ids="0"
    for u in $user_ids; do
        for pkg in org.froggerpro.veil org.torproject.android org.torproject.torbrowser; do
            puid=$(pm list packages -U --user "$u" "$pkg" 2>/dev/null | awk -v p="package:$pkg" '$1 == p { sub(/^uid:/, "", $2); print $2; exit }')
            if [ -n "$puid" ]; then
                [ "$u" -gt 0 ] && [ "$puid" -lt 100000 ] && puid=$(( u * 100000 + puid ))
                uids="$uids $puid"
            fi
        done
    done
    echo "$uids" | tr ' ' '\n' | sort -u | grep -E '^[1-9][0-9]*$'
}

# Fail-closed Tor/VPN kill-switch for Dark mode:
# - Drops all non-loopback IPv6 (prevents IPv6 clearnet leaks)
# - On IPv4 allows loopback, VPN tunnels (tun+/wg+), DHCP, and Tor process UIDs
# - Drops all other clearnet egress
fw_tor_guard() {
    case "$1" in
        on)
            # Slow lookups first, while the previous rules still stand.
            tor_uids=$(detect_tor_uids)
            ims_out=""
            netc_on netc_dark_ims && ims_out=$(ims_ifaces)
            fw_swap_begin || return 1
            fw_clear_all
            fw_hardened_in_apply "$ims_out"
            fw_block_forward
            if command -v ip6tables >/dev/null 2>&1; then
                ip6tables -w -N KAERU_DARK_OUT 2>/dev/null || true
                ip6tables -w -F KAERU_DARK_OUT
                ip6tables -w -A KAERU_DARK_OUT -o lo -j RETURN
                if netc_on netc_dark_ims; then
                    # Link upkeep only: these carry no app data, but without them IPv6 networks
                    # (IPv6-only carriers, 464xlat) lose their address and router.
                    for t in router-solicitation neighbour-solicitation neighbour-advertisement; do
                        ip6tables -w -A KAERU_DARK_OUT -p ipv6-icmp --icmpv6-type "$t" -j RETURN
                    done
                    ip6tables -w -A KAERU_DARK_OUT -p udp --sport 546 --dport 547 -j RETURN
                fi
                for i in $ims_out; do
                    ip6tables -w -A KAERU_DARK_OUT -o "$i" -j RETURN
                done
                ip6tables -w -A KAERU_DARK_OUT -j REJECT --reject-with icmp6-adm-prohibited 2>/dev/null || \
                    ip6tables -w -A KAERU_DARK_OUT -j DROP
                ip6tables -w -I OUTPUT 1 -j KAERU_DARK_OUT
            fi
            if command -v iptables >/dev/null 2>&1; then
                iptables -w -N KAERU_DARK_OUT 2>/dev/null || true
                iptables -w -F KAERU_DARK_OUT
                iptables -w -A KAERU_DARK_OUT -o lo -j RETURN
                iptables -w -A KAERU_DARK_OUT -o tun+ -j RETURN
                iptables -w -A KAERU_DARK_OUT -o wg+ -j RETURN
                iptables -w -A KAERU_DARK_OUT -p udp --sport 68 --dport 67 -j RETURN
                for i in $ims_out; do
                    iptables -w -A KAERU_DARK_OUT -o "$i" -j RETURN
                done
                for u in $tor_uids; do
                    iptables -w -A KAERU_DARK_OUT -m owner --uid-owner "$u" -j RETURN 2>/dev/null || true
                done
                # Also allow established loopback/existing Tor handshakes.
                iptables -w -A KAERU_DARK_OUT -m conntrack --ctstate ESTABLISHED,RELATED -o tun+ -j RETURN 2>/dev/null || true
                iptables -w -A KAERU_DARK_OUT -j REJECT --reject-with icmp-port-unreachable 2>/dev/null || \
                    iptables -w -A KAERU_DARK_OUT -j DROP
                iptables -w -I OUTPUT 1 -j KAERU_DARK_OUT
            fi
            if ! guard_rules_active dark_tor; then
                log "ERROR: Dark guard did not install in both address families." >&2
                if [ "$(cat "$MODE_FILE" 2>/dev/null)" = dark ]; then
                    log "Keeping all outbound traffic blocked until the guard is restored or you leave Dark mode." >&2
                    FW_HOLDING=0   # the rule stays; the next guard change may drop it
                else
                    fw_hold off
                fi
                return 1
            fi
            fw_hold off
            echo "dark_tor" > "$GUARD_FILE" || return 1
            if netc_on netc_dark_ims; then
                if [ -n "$ims_out" ]; then
                    log "Carrier voice (IMS) kept open on: $(echo "$ims_out" | tr '\n' ' ')"
                else
                    log "WARNING: no IMS network found; calls/SMS over IMS may fail. Run 'kaeru-mode net-compat refresh' once it connects."
                fi
            fi
            if [ -z "$tor_uids" ]; then
                log "Tor kill-switch ON (no running Tor UID detected yet: only loopback + tun/wg allowed; start Tor before enabling or re-run tor-guard on)."
            else
                log "Tor kill-switch ON (allowed UIDs: $(echo "$tor_uids" | tr '\n' ' '); IPv6 blocked)."
            fi
            ;;
        off)
            [ "$(cat "$MODE_FILE" 2>/dev/null)" != dark ] ||
                die "leave Dark mode before disabling its Tor kill-switch"
            [ "$(cat "$GUARD_FILE" 2>/dev/null)" = dark_tor ] || return 0
            restore_posture_guard || return 1
            log "Tor kill-switch OFF."
            ;;
        *)
            die "usage: kaeru-mode tor-guard <on|off>"
            ;;
    esac
}

# Total network airgap for Lab / Malware / Forensic analysis (loopback only).
fw_airgap() {
    case "$1" in
        on)
            fw_swap_begin || return 1
            fw_clear_all
            for bin in iptables ip6tables; do
                command -v "$bin" >/dev/null 2>&1 || continue
                "$bin" -w -N KAERU_AIRGAP_OUT 2>/dev/null || true
                "$bin" -w -F KAERU_AIRGAP_OUT
                "$bin" -w -A KAERU_AIRGAP_OUT -o lo -j RETURN
                "$bin" -w -A KAERU_AIRGAP_OUT -j DROP
                "$bin" -w -I OUTPUT 1 -j KAERU_AIRGAP_OUT

                "$bin" -w -N KAERU_AIRGAP_IN 2>/dev/null || true
                "$bin" -w -F KAERU_AIRGAP_IN
                "$bin" -w -A KAERU_AIRGAP_IN -i lo -j RETURN
                "$bin" -w -A KAERU_AIRGAP_IN -j DROP
                "$bin" -w -I INPUT 1 -j KAERU_AIRGAP_IN
            done
            fw_block_forward
            if ! guard_rules_active lab_airgap; then
                log "ERROR: Lab airgap did not install in both address families." >&2
                FW_HOLDING=0   # the rule stays until the previous guard is back
                restore_posture_guard || log "ERROR: could not restore the previous posture firewall." >&2
                return 1
            fi
            fw_hold off
            echo "lab_airgap" > "$GUARD_FILE" || return 1
            log "Lab Airgap ON (all non-loopback IPv4/IPv6 blocked)."
            ;;
        off)
            [ "$(cat "$GUARD_FILE" 2>/dev/null)" = lab_airgap ] || return 0
            restore_posture_guard || return 1
            log "Lab Airgap OFF."
            ;;
        *)
            die "usage: kaeru-mode airgap <on|off>"
            ;;
    esac
}

# --- Parrot "our own AnonSurf": Tor inside the Parrot chroot -----------------------------------
# NOTE: the Parrot chroot shares the host network namespace and its tools run as root, so a
# transparent nat REDIRECT of its traffic cannot be scoped to the chroot without capturing all
# device traffic. We therefore run Tor on loopback (SOCKS 9050, DNS 5353, TransPort 9040) inside
# the chroot; tools reach it via that SOCKS, and the RyuHeart "Check Tor IP" button validates
# egress. A device-wide transparent redirect is intentionally NOT installed. KAERU_PARROT_OUT is
# created as an empty marker chain (never touching netd's chains) so status detection and the
# approved chain name hold; transparent rules are deferred to live validation after a ROM build.
PARROT_MNT="/data/local/chroots/parrot"
PARROT_TOR_STATE="$STATE_DIR/parrot-tor.on"

# tor's command line is "tor -f /tmp/kaeru-parrot-torrc" (the DataDirectory is only in the file).
# Anchored: an unanchored pattern also matches any sh -c whose script text contains it.
PARROT_TOR_MATCH="^tor -f /tmp/kaeru-parrot-torrc"

parrot_tor_running() {
    pgrep -f "$PARROT_TOR_MATCH" >/dev/null 2>&1
}

# active (exit 0) | inactive (exit 1) | unknown (exit 2, iptables unavailable/errors)
# Active means our Tor process is actually running; a leftover state file or marker chain from a
# crashed Tor is not "active" (it would otherwise block Dark mode forever).
anonsurf_status() {
    command -v iptables >/dev/null 2>&1 || { echo unknown; return 2; }
    iptables -w -S >/dev/null 2>&1 || { echo unknown; return 2; }
    if parrot_tor_running; then
        echo active; return 0
    fi
    echo inactive; return 1
}

parrot_tor() {
    scripts="${CHROOT_SCRIPTS:-/system_ext/bin}"
    case "$1" in
        start)
            [ -x "$PARROT_MNT/usr/bin/apt" ] || die "Parrot chroot not created (run parrot-create.sh)"
            is_mounted "$PARROT_MNT" || CHROOT=parrot sh "$scripts/ba-mount.sh" >/dev/null 2>&1 \
                || die "could not mount the Parrot chroot"
            # torrc on the chroot's tmpfs; loopback only. ba-enter.sh runs its arguments as a
            # command, so the script needs an explicit shell (it has no -c option of its own).
            CHROOT=parrot sh "$scripts/ba-enter.sh" /bin/sh -c '
                command -v tor >/dev/null 2>&1 || exit 3
                mkdir -p /tmp/kaeru-parrot-tor && chmod 0700 /tmp/kaeru-parrot-tor
                cat > /tmp/kaeru-parrot-torrc <<EOF
DataDirectory /tmp/kaeru-parrot-tor
SocksPort 127.0.0.1:9050
DNSPort 127.0.0.1:5353
TransPort 127.0.0.1:9040
Log notice file /tmp/kaeru-parrot-tor/tor.log
EOF
                pgrep -f "^tor -f /tmp/kaeru-parrot-torrc" >/dev/null 2>&1 && exit 0
                : > /tmp/kaeru-parrot-tor/tor.log
                setsid tor -f /tmp/kaeru-parrot-torrc </dev/null >/dev/null 2>&1 &
                exit 0'
            rc=$?
            [ "$rc" -eq 3 ] && die "Parrot has no tor installed (apt-get install -y tor inside the chroot)"
            [ "$rc" -eq 0 ] || die "could not start Tor in the Parrot chroot (ba-enter exit $rc)"
            # Make sure Tor actually came up (a bad torrc or a busy port makes it exit at once).
            i=0
            while [ $i -lt 10 ]; do
                parrot_tor_running && grep -q "Opened Socks listener" "$PARROT_MNT/tmp/kaeru-parrot-tor/tor.log" 2>/dev/null && break
                sleep 1; i=$((i + 1))
            done
            if ! parrot_tor_running; then
                tail -n 5 "$PARROT_MNT/tmp/kaeru-parrot-tor/tor.log" 2>/dev/null >&2
                die "Tor exited right after starting in the Parrot chroot (log: $PARROT_MNT/tmp/kaeru-parrot-tor/tor.log)"
            fi
            # Empty marker chain (detection; never touches netd).
            command -v iptables >/dev/null 2>&1 && { iptables -w -N KAERU_PARROT_OUT 2>/dev/null || true; }
            mkdir -p "${PARROT_TOR_STATE%/*}" 2>/dev/null || true
            : > "$PARROT_TOR_STATE"
            log "Parrot Tor ON (SOCKS 127.0.0.1:9050, DNS :5353 inside the chroot). Verify with Check Tor IP."
            ;;
        stop)
            pkill -f "$PARROT_TOR_MATCH" 2>/dev/null || true
            command -v iptables >/dev/null 2>&1 && { iptables -w -F KAERU_PARROT_OUT 2>/dev/null || true; iptables -w -X KAERU_PARROT_OUT 2>/dev/null || true; }
            rm -f "$PARROT_TOR_STATE" 2>/dev/null || true
            log "Parrot Tor OFF."
            ;;
        *)
            die "usage: kaeru-mode parrot-tor <start|stop>"
            ;;
    esac
}

# Mount/unmount RAM-only tmpfs workspace for Dark mode.
# Uses `noswap` (Linux 6.4+) so tmpfs pages cannot be compressed into zram and written back
# to /data/per_boot/zram when mmd RAM expansion is enabled; falls back if unsupported.
mount_ram_tmpfs() {
    opts="$1"; target="$2"
    mount -t tmpfs -o "${opts},noswap" tmpfs "$target" 2>/dev/null || \
        mount -t tmpfs -o "$opts" tmpfs "$target"
}

dark_tmp_mount() {
    mkdir -p "$DARK_TMP"
    chmod 700 "$DARK_TMP"
    if ! is_mounted "$DARK_TMP"; then
        mount_ram_tmpfs "size=512M,mode=0700,nosuid,nodev" "$DARK_TMP" || die "cannot mount RAM workspace $DARK_TMP"
    fi
}

dark_tmp_wipe() {
    if is_mounted "$DARK_TMP"; then
        rm -rf "${DARK_TMP:?}"/* "${DARK_TMP:?}"/.[!.]* 2>/dev/null || true
        umount "$DARK_TMP" 2>/dev/null || umount -l "$DARK_TMP" 2>/dev/null || true
    fi
    rm -rf "$DARK_TMP" 2>/dev/null || true
}

# Amnesic RAM-backed overlayfs chroot on top of Kali or BlackArch (zero writes to ext4 image,
# no /mnt/sdcard bind so Dark sessions cannot touch personal storage).
chroot_base_mnt() {
    case "$1" in
        blackarch) echo "/data/local/chroots/blackarch" ;;
        kali)      echo "/data/local/nhsystem/kali-arm64" ;;
        alpine)    echo "/data/local/chroots/alpine" ;;
        parrot)    echo "/data/local/chroots/parrot" ;;
        *)         die "unknown chroot '$1' (expected kali, blackarch, alpine, or parrot)" ;;
    esac
}

dark_overlay_mount() {
    c="${1:-kali}"
    base=$(chroot_base_mnt "$c")
    # Ensure base chroot image is loop-mounted first.
    if ! is_mounted "$base"; then
        [ -f "$CHROOT_SCRIPTS/ba-mount.sh" ] || die "ba-mount.sh not found"
        CHROOT="$c" sh "$CHROOT_SCRIPTS/ba-mount.sh" >/dev/null || die "cannot mount base $c chroot"
    fi

    root_dir="$DARK_OVL/$c"
    ram_dir="$root_dir/ram"
    merged="$root_dir/merged"
    mkdir -p "$ram_dir" "$merged"

    if ! is_mounted "$ram_dir"; then
        mount_ram_tmpfs "size=1024M,mode=0755,nosuid,nodev" "$ram_dir" || die "cannot mount overlay tmpfs"
    fi
    mkdir -p "$ram_dir/upper" "$ram_dir/work"

    if ! is_mounted "$merged"; then
        mount -t overlay overlay \
            -o "lowerdir=$base,upperdir=$ram_dir/upper,workdir=$ram_dir/work" \
            "$merged" || die "overlayfs mount failed for $c"
    fi

    # Pseudo filesystems as ba-mount.sh makes them (read-only /sys and /proc/sys, a minimal /dev
    # without the phone's partitions); intentionally NO /mnt/sdcard bind. /dev/shm is RAM below.
    ( CHROOT="$c"; . "$CHROOT_SCRIPTS/ba-common.sh"; ba_mount_pseudo "$merged" noshm ) \
        || die "overlay pseudo filesystems failed for $c"
    for pair in \
        "/dev/shm|mode=1777,nosuid,nodev" \
        "/tmp|mode=1777,nosuid,nodev" \
        "/run|mode=0755,nosuid,nodev"
    do
        sub=${pair%%|*}
        opts=${pair#*|}
        tgt="$merged$sub"
        mkdir -p "$tgt"
        if ! is_mounted "$tgt"; then
            mount_ram_tmpfs "$opts" "$tgt" || die "overlay tmpfs failed: $tgt"
        fi
    done

    # Bind the Dark RAM workspace inside /mnt/dark-tmp so files stay strictly in RAM.
    dark_tmp_mount
    mkdir -p "$merged/mnt/dark-tmp"
    if ! is_mounted "$merged/mnt/dark-tmp"; then
        mount -o bind "$DARK_TMP" "$merged/mnt/dark-tmp" || true
    fi

    # Neutralize clearnet DNS inside the amnesic overlay (forces socks5h / Tor DNS).
    rm -f "$merged/etc/resolv.conf" 2>/dev/null || true
    printf '# Amnesic Dark overlay: use SOCKS5h (127.0.0.1:9050) for DNS\nnameserver 127.0.0.1\n' > "$merged/etc/resolv.conf"

    log "amnesic overlay ready: $merged (RAM-only, no sdcard)"
}

# PIDs whose root directory is $1 or below it. One `ls` for all processes: a readlink per
# process forks ~850 times on this phone and takes about 30 s.
pids_rooted_under() {
    ls -l /proc/[0-9]*/root 2>/dev/null | awk -v m="$1" '
        { t = $NF; l = $(NF - 2) }
        t == m || index(t, m "/") == 1 { sub("^/proc/", "", l); sub("/root$", "", l); print l }'
}

dark_overlay_umount_one() {
    c="$1"
    root_dir="$DARK_OVL/$c"
    ram_dir="$root_dir/ram"
    merged="$root_dir/merged"
    [ -d "$root_dir" ] || return 0

    # Terminate any processes rooted inside this overlay.
    pids=$(pids_rooted_under "$merged")
    if [ -n "$pids" ]; then
        # shellcheck disable=SC2086
        kill -TERM $pids 2>/dev/null || true
        sleep 0.3
        pids=$(pids_rooted_under "$merged")
        # shellcheck disable=SC2086
        [ -n "$pids" ] && kill -KILL $pids 2>/dev/null || true
    fi

    for sub in /mnt/dark-tmp /run /tmp /dev/shm /dev/pts /dev/bus/usb /dev /sys \
        /proc/sysrq-trigger /proc/sys/net /proc/sys /proc; do
        tgt="$merged$sub"
        if is_mounted "$tgt"; then
            umount "$tgt" 2>/dev/null || umount -l "$tgt" 2>/dev/null || true
        fi
    done
    if is_mounted "$merged"; then
        umount "$merged" 2>/dev/null || umount -l "$merged" 2>/dev/null || true
    fi
    if is_mounted "$ram_dir"; then
        rm -rf "${ram_dir:?}"/* 2>/dev/null || true
        umount "$ram_dir" 2>/dev/null || umount -l "$ram_dir" 2>/dev/null || true
    fi
    rm -rf "$root_dir" 2>/dev/null || true
    log "amnesic overlay wiped: $c"
}

dark_overlay_umount() {
    target="${1:-all}"
    case "$target" in
        all)
            dark_overlay_umount_one kali
            dark_overlay_umount_one blackarch
            dark_overlay_umount_one alpine
            dark_overlay_umount_one parrot
            rmdir "$DARK_OVL" 2>/dev/null || true
            ;;
        kali|blackarch|alpine|parrot)
            dark_overlay_umount_one "$target"
            ;;
        *)
            die "usage: kaeru-mode dark-overlay-umount [kali|blackarch|alpine|parrot|all]"
            ;;
    esac
}

# chroot into $2 under a private UTS namespace whose hostname is $1 (the chroot profile name), so
# prompts and window titles name the chroot instead of the phone's shared hostname.
named_chroot() {
    _name="$1" _root="$2"; shift 2
    # Through kaeru-chroot-exec, like ba-enter.sh: no escape capabilities inside.
    ( CHROOT="$_name"; . "$CHROOT_SCRIPTS/ba-common.sh"; ba_exec_in "$_root" -u "$_name" "$@" )
    exit $?
}

dark_overlay_enter() {
    c="${1:-kali}"; shift || true
    dark_overlay_mount "$c" >/dev/null
    merged="$DARK_OVL/$c/merged"
    if [ "$#" -gt 0 ]; then
        named_chroot "$c" "$merged" /usr/bin/env -i \
            HOME=/root USER=root TERM="${TERM:-xterm-256color}" \
            HISTFILE=/dev/null HISTSIZE=0 \
            KAERU_DARK_OVERLAY=1 \
            PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin \
            "$@"
    elif [ -x "$merged/bin/bash" ]; then
        named_chroot "$c" "$merged" /usr/bin/env -i \
            HOME=/root USER=root TERM="${TERM:-xterm-256color}" \
            HISTFILE=/dev/null HISTSIZE=0 \
            KAERU_DARK_OVERLAY=1 \
            PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin \
            /bin/bash --norc -c 'export PS1="\[\e[1;35m\][DARK-RAM:'"$c"']\[\e[0m\] \w# "; echo "Amnesic RAM overlay active (no disk persistence, no /mnt/sdcard, HISTFILE=/dev/null)."; exec /bin/bash --norc'
    else
        named_chroot "$c" "$merged" /usr/bin/env -i \
            HOME=/root USER=root TERM="${TERM:-xterm-256color}" \
            HISTFILE=/dev/null HISTSIZE=0 \
            KAERU_DARK_OVERLAY=1 \
            PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin \
            /bin/sh -c 'export PS1="[DARK-RAM:'"$c"'] \w# "; echo "Amnesic RAM overlay active (no disk persistence, no /mnt/sdcard, HISTFILE=/dev/null)."; exec /bin/sh'
    fi
}

# Tor management inside a chroot with RAM-only DataDirectory + ControlPort for NEWNYM.
tor_start() {
    c="${1:-kali}"
    [ -f "$CHROOT_SCRIPTS/ba-enter.sh" ] || die "ba-enter.sh not found"
    CHROOT="$c" sh "$CHROOT_SCRIPTS/ba-mount.sh" >/dev/null || die "cannot mount $c"
    tor_start_in_chroot "$c" || return 1
    # The Dark kill-switch allows Tor by UID, read when it is armed: re-arm it now so a Tor
    # started after the switch is not blocked by it.
    if [ "$(cat "$GUARD_FILE" 2>/dev/null)" = "dark_tor" ]; then
        fw_tor_guard on
    fi
}

tor_start_in_chroot() {
    c="$1"
    CHROOT="$c" sh "$CHROOT_SCRIPTS/ba-enter.sh" /bin/sh -c '
        command -v tor >/dev/null || { echo "NO_TOR"; exit 127; }
        if pgrep -x tor >/dev/null; then
            echo "Tor is already running (pid $(pgrep -x tor | tr "\n" " "))."
            exit 0
        fi
        mkdir -p /tmp/tor-data && chmod 700 /tmp/tor-data
        tor_user=""
        for u in debian-tor _tor tor; do
            id "$u" >/dev/null 2>&1 && { tor_user="$u"; break; }
        done
        if [ -z "$tor_user" ]; then
            useradd -r -s /usr/sbin/nologin _tor 2>/dev/null || adduser -S -H -s /sbin/nologin _tor 2>/dev/null || true
            id _tor >/dev/null 2>&1 && tor_user="_tor"
        fi
        if [ -z "$tor_user" ]; then
            echo "ERROR: could not find or create a non-root Tor user (refusing to run Tor as root)." >&2
            exit 1
        fi
        chown -R "$tor_user" /tmp/tor-data
        # Ensure chroot tor user has Android inet group (3003) for outbound sockets.
        getent group 3003 >/dev/null 2>&1 || groupadd -g 3003 aid_inet 2>/dev/null || addgroup -g 3003 aid_inet 2>/dev/null || true
        usermod -aG 3003 "$tor_user" 2>/dev/null || addgroup "$tor_user" aid_inet 2>/dev/null || true
        cat > /tmp/torrc.kaeru <<EOF
SocksPort 127.0.0.1:9050
ControlPort 127.0.0.1:9051
CookieAuthentication 1
CookieAuthFile /tmp/tor-data/control_auth_cookie
CookieAuthFileGroupReadable 1
DataDirectory /tmp/tor-data
Log notice file /tmp/tor.log
User $tor_user
EOF
        setsid tor -f /tmp/torrc.kaeru --RunAsDaemon 1 </dev/null >/tmp/tor-start.log 2>&1 || \
            setsid tor -f /tmp/torrc.kaeru </dev/null >/tmp/tor-start.log 2>&1 &
        i=0
        while [ "$i" -lt 20 ]; do
            pgrep -x tor >/dev/null && grep -q "Bootstrapped 100%" /tmp/tor.log 2>/dev/null && break
            sleep 0.5
            i=$((i + 1))
        done
        if pgrep -x tor >/dev/null; then
            echo "Tor started (pid $(pgrep -x tor | head -n 1))."
            tail -n 3 /tmp/tor.log 2>/dev/null || true
        else
            echo "Tor failed to start:"
            tail -n 10 /tmp/tor-start.log /tmp/tor.log 2>/dev/null || true
            exit 1
        fi
    '
}

tor_stop() {
    pkill -x tor 2>/dev/null && log "Tor stopped." || log "Tor was not running."
    for base in /data/local/nhsystem/kali-arm64 /data/local/chroots/blackarch /data/local/chroots/alpine /data/local/chroots/parrot; do
        rm -rf "$base/tmp/tor-data" "$base/tmp/torrc.kaeru" "$base/tmp/tor.log" "$base/tmp/tor-start.log" 2>/dev/null || true
    done
}

tor_newnym() {
    cookie=""
    for base in /data/local/nhsystem/kali-arm64 /data/local/chroots/blackarch /data/local/chroots/alpine /data/local/chroots/parrot; do
        if [ -r "$base/tmp/tor-data/control_auth_cookie" ]; then
            cookie="$base/tmp/tor-data/control_auth_cookie"
            break
        fi
    done
    [ -n "$cookie" ] || die "Tor control cookie not found (start Tor with kaeru-mode tor-start first)"
    hex=$(od -An -tx1 "$cookie" 2>/dev/null | tr -d ' \n')
    [ -n "$hex" ] || die "could not read Tor control cookie"
    # Use chroot python3 or nc to send SIGNAL NEWNYM to 127.0.0.1:9051.
    for c in kali blackarch alpine parrot; do
        base=$(chroot_base_mnt "$c")
        if [ -x "$base/usr/bin/python3" ]; then
            ( CHROOT="$c"; . "$CHROOT_SCRIPTS/ba-common.sh"; ba_run_in "$base" /usr/bin/python3 -c "
import socket
s = socket.create_connection(('127.0.0.1', 9051), timeout=5)
s.sendall(b'AUTHENTICATE $hex\r\nSIGNAL NEWNYM\r\nQUIT\r\n')
resp = s.recv(512).decode('utf-8', 'replace')
s.close()
print(resp.strip())
raise SystemExit(0 if resp.count('250 OK') >= 2 else 1)
" ) && { log "Tor circuit rotated (NEWNYM)."; return 0; }
        fi
    done
    die "could not send SIGNAL NEWNYM (python3 not found in mounted chroot)"
}

# Prints where adbd accepts plain network connections, or nothing. adbd prefers
# service.adb.listen_addrs (RyuHeart sets it for a loopback-only listener) over the TCP port.
adb_net_listener() {
    adb_addrs=$(getprop service.adb.listen_addrs 2>/dev/null)
    adb_tcp=$(getprop service.adb.tcp.port 2>/dev/null)
    if [ -n "$adb_addrs" ]; then
        echo "$adb_addrs"
    elif [ "${adb_tcp:-0}" -gt 0 ] 2>/dev/null; then
        echo "$adb_tcp"
    fi
}

close_adb_net_listener() {
    setprop service.adb.listen_addrs "" 2>/dev/null || true
    setprop service.adb.tcp.port -1 2>/dev/null || true
}

# Mode transitions.
disable_adb_all() {
    settings put global adb_enabled 0 2>/dev/null || true
    settings put global adb_wifi_enabled 0 2>/dev/null || true
    if [ -n "$(adb_net_listener)" ]; then
        close_adb_net_listener
        # Restart only a running daemon: starting it here would undo the settings above.
        if [ "$(getprop init.svc.adbd 2>/dev/null)" = running ]; then
            stop adbd 2>/dev/null || true
            start adbd 2>/dev/null || true
        fi
    fi
}

clear_http_proxy() {
    settings put global http_proxy :0 2>/dev/null || true
    settings delete global http_proxy 2>/dev/null || true
}

# Dark and RF switch radios off; Ops and Lab give them back. The state before the first
# restrictive posture is kept (Dark -> RF still remembers the original), and Hardened leaves it
# alone, so Dark -> Hardened (also at boot) stays radio-quiet until Ops/Lab.
RADIOS_SAVED="$STATE_DIR/radios.saved"

radios_save() {
    local bt loc nfc tmp
    [ -f "$RADIOS_SAVED" ] && return 0
    bt=$(settings get global bluetooth_on 2>/dev/null) || return 1
    loc=$(settings get secure location_mode 2>/dev/null) || return 1
    case "$bt" in 0|1|null) ;; *) return 1 ;; esac
    case "$loc" in [0-9]|null) ;; *) return 1 ;; esac
    nfc=$(dumpsys nfc 2>/dev/null) || return 1
    nfc=$(printf '%s\n' "$nfc" | sed -n 's/^ *mState=//p' | head -n 1)
    tmp=$(mktemp "$RADIOS_SAVED.XXXXXX") || return 1
    if ! printf 'bt=%s\nloc=%s\nnfc=%s\n' "$bt" "$loc" "$nfc" > "$tmp" ||
        ! mv -f "$tmp" "$RADIOS_SAVED"; then
        rm -f "$tmp"
        return 1
    fi
}

radios_restore() {
    local bt loc nfc failed=0
    [ -f "$RADIOS_SAVED" ] || return 0
    bt=$(sed -n 's/^bt=//p' "$RADIOS_SAVED") || return 1
    loc=$(sed -n 's/^loc=//p' "$RADIOS_SAVED") || return 1
    nfc=$(sed -n 's/^nfc=//p' "$RADIOS_SAVED") || return 1
    if [ "$bt" = 1 ]; then
        cmd bluetooth_manager enable 2>/dev/null || svc bluetooth enable 2>/dev/null || failed=1
    fi
    case "$loc" in
        [1-9]) settings put secure location_mode "$loc" 2>/dev/null || failed=1 ;;
    esac
    case "$nfc" in
        on|"turning on") svc nfc enable 2>/dev/null || failed=1 ;;
    esac
    [ "$failed" = 0 ] || return 1
    rm -f "$RADIOS_SAVED" || return 1
    log "Radio restore commands accepted (bt=${bt:-?} location=${loc:-?} nfc=${nfc:-?})."
}

# Keep the first scanning preference across Dark, RF and Hardened transitions.
scans_disable() {
    local saved="$STATE_DIR/scans.saved" wifi ble tmp
    if [ ! -f "$saved" ]; then
        wifi=$(settings get global wifi_scan_always_enabled) || return 1
        ble=$(settings get global ble_scan_always_enabled) || return 1
        case "$wifi" in 0|1|null) ;; *) return 1 ;; esac
        case "$ble" in 0|1|null) ;; *) return 1 ;; esac
        tmp=$(mktemp "$STATE_DIR/.scans.XXXXXX") || return 1
        if ! printf '%s %s\n' "$wifi" "$ble" > "$tmp" || ! mv -f "$tmp" "$saved"; then
            rm -f "$tmp"
            return 1
        fi
    fi
    settings put global wifi_scan_always_enabled 0 || return 1
    settings put global ble_scan_always_enabled 0
}

scans_restore() {
    local saved="$STATE_DIR/scans.saved" wifi ble key value
    [ -f "$saved" ] || return 0
    read -r wifi ble < "$saved" || return 1
    case "$wifi" in 0|1|null) ;; *) return 1 ;; esac
    case "$ble" in 0|1|null) ;; *) return 1 ;; esac
    for key in wifi_scan_always_enabled ble_scan_always_enabled; do
        if [ "$key" = wifi_scan_always_enabled ]; then value=$wifi; else value=$ble; fi
        case "$value" in
            0|1) settings put global "$key" "$value" || return 1 ;;
            null) settings delete global "$key" >/dev/null || return 1 ;;
            *) return 1 ;;
        esac
    done
    rm -f "$saved"
}

# RF Silent owns airplane mode until the user leaves RF Silent.
rf_airplane_enable() {
    local saved="$STATE_DIR/rf-airplane.saved" prior tmp current
    if [ ! -f "$saved" ]; then
        prior=$(settings get global airplane_mode_on) || return 1
        case "$prior" in 0|1|null) ;; *) return 1 ;; esac
        tmp=$(mktemp "$STATE_DIR/.rf-airplane.XXXXXX") || return 1
        if ! printf '%s\n' "$prior" > "$tmp" || ! mv -f "$tmp" "$saved"; then
            rm -f "$tmp"
            return 1
        fi
    fi
    cmd connectivity airplane-mode enable && return 0
    # Discard only a snapshot from this attempt, after confirming nothing changed.
    if [ -n "${prior:-}" ] && current=$(settings get global airplane_mode_on) &&
        [ "$current" = "$prior" ]; then
        rm -f "$saved"
    fi
    return 1
}

rf_airplane_restore() {
    local saved="$STATE_DIR/rf-airplane.saved" prior action
    if [ ! -f "$saved" ]; then
        # Older builds did not save the original state before enabling airplane mode.
        if [ "$(cat "$MODE_FILE" 2>/dev/null)" = rf ]; then
            cmd connectivity airplane-mode disable
            return $?
        fi
        return 0
    fi
    prior=$(cat "$saved") || return 1
    case "$prior" in
        1) action=enable ;;
        0|null) action=disable ;;
        *) return 1 ;;
    esac
    cmd connectivity airplane-mode "$action" || return 1
    rm -f "$saved"
}

# Captive portal detection is independent of the radio snapshot. Hardened keeps
# radios quiet after Dark, but still needs Wi-Fi sign-in.
portal_disable() {
    local saved="$STATE_DIR/captive-portal.saved" prior
    if [ ! -f "$saved" ]; then
        prior=
        if [ -f "$RADIOS_SAVED" ]; then
            prior=$(sed -n 's/^captive=//p' "$RADIOS_SAVED") || return 1
        fi
        if [ -z "$prior" ]; then
            prior=$(settings get global captive_portal_mode 2>/dev/null) || return 1
        fi
        case "$prior" in 0|1|2|null) ;; *) return 1 ;; esac
        (umask 077; printf '%s\n' "$prior" > "$saved") || return 1
    fi
    settings put global captive_portal_mode 0
}

portal_restore() {
    local saved="$STATE_DIR/captive-portal.saved" prior tmp
    if [ -f "$saved" ]; then
        prior=$(cat "$saved") || return 1
    elif [ -f "$RADIOS_SAVED" ]; then
        # Older builds saved this in the radio snapshot, including across reboots.
        prior=$(sed -n 's/^captive=//p' "$RADIOS_SAVED") || return 1
        case "$prior" in
            0|1|2|null) ;;
            '') return 0 ;;
            *) return 1 ;;
        esac
        # Ops/Lab will remove the radio snapshot even if Settings is unavailable.
        tmp=$(mktemp "$saved.XXXXXX") || return 1
        if ! printf '%s\n' "$prior" > "$tmp" || ! mv -f "$tmp" "$saved"; then
            rm -f "$tmp"
            return 1
        fi
    else
        return 0
    fi
    case "$prior" in
        0|1|2) settings put global captive_portal_mode "$prior" || return 1 ;;
        null) settings delete global captive_portal_mode >/dev/null || return 1 ;;
        '') return 0 ;;
        *) return 1 ;;
    esac
    if [ -f "$RADIOS_SAVED" ]; then
        sed -i '/^captive=/d' "$RADIOS_SAVED" || return 1
    fi
    rm -f "$saved"
}

portal_clear_old_probe_overrides() {
    local key value
    for key in captive_portal_http_url captive_portal_https_url captive_portal_fallback_url captive_portal_other_fallback_urls; do
        value=$(settings get global "$key" 2>/dev/null) || continue
        case "$key:$value" in
            captive_portal_http_url:http://connectivitycheck.reapingonline.org/generate_204|\
            captive_portal_https_url:https://connectivitycheck.reapingonline.org/generate_204|\
            captive_portal_fallback_url:http://connectivitycheck.reapingonline.org/gen_204|\
            captive_portal_other_fallback_urls:http://grapheneos.online/generate_204)
                settings delete global "$key" >/dev/null 2>&1 || true ;;
        esac
    done
}

set_mode() {
    local had_radio_snapshot had_airplane_snapshot
    mode="$1"; shift || true
    unmount_chroots=0
    [ "$1" = "--unmount-chroots" ] && unmount_chroots=1
    # Burn: also kill whatever still runs inside (open shells, X clients), or ba-umount refuses.
    [ "$1" = "--unmount-chroots-force" ] && unmount_chroots=2
    mkdir -p "$STATE_DIR"
    chmod 700 "$STATE_DIR"

    case "$mode" in
        ops)
            rf_airplane_restore || die "could not restore airplane mode"
            fw_clear_all
            portal_restore || log "WARNING: could not restore captive portal detection."
            radios_restore || log "WARNING: could not restore all radio settings. Keeping the snapshot for retry."
            scans_restore || log "WARNING: could not restore background scanning preferences."
            dns_restore
            dark_overlay_umount all >/dev/null 2>&1 || true
            dark_tmp_wipe
            apply_baseline_sysctls
            echo "ops" > "$MODE_FILE"
            [ -x /system_ext/bin/kaeru-glyph ] && /system_ext/bin/kaeru-glyph cue ops || true
            log "OS mode -> OPS (standard pentest posture; firewall guards cleared)."
            ;;
        hardened)
            dark_overlay_umount all >/dev/null 2>&1 || true
            dark_tmp_wipe
            tor_stop >/dev/null 2>&1 || true
            setenforce 1 2>/dev/null || true
            clear_http_proxy
            dns_restore
            scans_disable || log "WARNING: could not disable background scanning."
            ip neigh flush all 2>/dev/null || true
            apply_baseline_sysctls
            fw_hardened_on || die "could not activate Hardened firewall"
            rf_airplane_restore || die "could not restore airplane mode"
            disable_adb_all
            portal_restore || log "WARNING: could not restore captive portal detection."
            if [ "$unmount_chroots" != 0 ] && [ -f "$CHROOT_SCRIPTS/ba-umount.sh" ]; then
                force=""
                [ "$unmount_chroots" = 2 ] && force="--force"
                for c in blackarch kali alpine parrot; do
                    # shellcheck disable=SC2086
                    CHROOT=$c sh "$CHROOT_SCRIPTS/ba-umount.sh" $force >/dev/null 2>&1 \
                        || log "WARNING: $c chroot is still mounted (processes inside?)."
                done
            fi
            echo "hardened" > "$MODE_FILE"
            [ -x /system_ext/bin/kaeru-glyph ] && /system_ext/bin/kaeru-glyph cue hardened || true
            log "OS mode -> HARDENED (SELinux Enforcing, ADB off, inbound firewall active)."
            ;;
        dark)
            # Dark's kill-switch would cut the Parrot chroot's Tor off; the two never run together.
            as=$(anonsurf_status); as_rc=$?
            if [ "$as_rc" = 0 ]; then
                die "AnonSurf is running in the Parrot chroot. Stop it first (RyuHeart -> Parrot privacy, or: kaeru-mode parrot-tor stop)."
            elif [ "$as_rc" = 2 ]; then
                log "WARNING: could not determine AnonSurf state (iptables unavailable); entering Dark anyway."
            fi
            radios_save || die "could not save radio settings"
            # DARK enforces the outbound Tor kill-switch: clearnet is dropped unless it goes via
            # Tor (loopback SOCKS, Orbot/Tor Browser UIDs), a VPN tunnel, or DHCP.
            fw_tor_guard on || die "could not activate Dark firewall"
            rf_airplane_restore || die "could not restore airplane mode"
            setenforce 1 2>/dev/null || true
            disable_adb_all
            clear_http_proxy
            cmd bluetooth_manager disable 2>/dev/null || svc bluetooth disable 2>/dev/null || true
            svc nfc disable 2>/dev/null || true
            settings put secure location_mode 0 2>/dev/null || true
            scans_disable || log "WARNING: could not disable background scanning."
            portal_disable || log "WARNING: could not disable captive portal detection."
            ip neigh flush all 2>/dev/null || true
            apply_baseline_sysctls
            dark_tmp_mount
            echo "dark" > "$MODE_FILE"
            [ -x /system_ext/bin/kaeru-glyph ] && /system_ext/bin/kaeru-glyph cue dark || true
            log "OS mode -> DARK (radios/ADB locked down, SELinux Enforcing, 512M RAM workspace mounted)."
            ;;
        lab)
            rf_airplane_restore || die "could not restore airplane mode"
            fw_clear_all
            portal_restore || log "WARNING: could not restore captive portal detection."
            radios_restore || log "WARNING: could not restore all radio settings. Keeping the snapshot for retry."
            scans_restore || log "WARNING: could not restore background scanning preferences."
            dns_restore
            dark_overlay_umount all >/dev/null 2>&1 || true
            dark_tmp_wipe
            mkdir -p "$LAB_DIR" 2>/dev/null || true
            apply_baseline_sysctls
            echo "lab" > "$MODE_FILE"
            [ -x /system_ext/bin/kaeru-glyph ] && /system_ext/bin/kaeru-glyph cue lab || true
            log "OS mode -> LAB (sandbox/analysis posture; workspace $LAB_DIR ready)."
            ;;
        rf)
            had_radio_snapshot=0
            [ -f "$RADIOS_SAVED" ] && had_radio_snapshot=1
            radios_save || die "could not save radio settings"
            had_airplane_snapshot=0
            [ -f "$STATE_DIR/rf-airplane.saved" ] && had_airplane_snapshot=1
            if ! rf_airplane_enable; then
                if [ "$had_airplane_snapshot" = 0 ] && [ -f "$STATE_DIR/rf-airplane.saved" ]; then
                    rf_airplane_restore || log "WARNING: could not roll back airplane mode."
                fi
                if [ "$had_radio_snapshot" = 0 ] && [ ! -f "$STATE_DIR/rf-airplane.saved" ]; then
                    rm -f "$RADIOS_SAVED"
                fi
                die "could not enable airplane mode"
            fi
            fw_clear_all
            dark_overlay_umount all >/dev/null 2>&1 || true
            dark_tmp_wipe
            cmd bluetooth_manager disable 2>/dev/null || svc bluetooth disable 2>/dev/null || true
            svc nfc disable 2>/dev/null || true
            settings put secure location_mode 0 2>/dev/null || true
            scans_disable || log "WARNING: could not disable background scanning."
            apply_baseline_sysctls
            echo "rf" > "$MODE_FILE"
            [ -x /system_ext/bin/kaeru-glyph ] && /system_ext/bin/kaeru-glyph cue rf || true
            log "OS mode -> RF SILENT (phone radios off; USB OTG ready for external Wi-Fi/SDR)."
            ;;
        *)
            die "unknown mode '$mode' (expected: ops|dark|hardened|lab|rf)"
            ;;
    esac
}

# Delete a directory tree without ever crossing into a mount below it: a chroot that is still
# mounted can hold binds of the phone's own /dev, which rm -rf would empty.
delete_tree() {
    [ -e "$1" ] || return 0
    find "$1" -xdev -depth -delete >/dev/null 2>&1 || true
}

# Duress: destroy containers. Kill everything running inside a chroot or Dark overlay, unmount
# them, then delete the chroot images and trees, RyuHeart's proot containers and the Lab workspace.
duress_wipe_containers() {
    for m in /data/local/chroots /data/local/nhsystem "$DARK_OVL"; do
        pids=$(pids_rooted_under "$m")
        # shellcheck disable=SC2086
        [ -n "$pids" ] && kill -9 $pids 2>/dev/null || true
    done
    for f in /proc/[0-9]*/cmdline; do
        [ -r "$f" ] || continue
        line=""
        read -r line < "$f" 2>/dev/null || [ -n "$line" ] || continue
        case "$line" in tx11-*) p=${f#/proc/}; kill -9 "${p%/cmdline}" 2>/dev/null || true ;; esac
    done
    dark_overlay_umount all >/dev/null 2>&1 &
    # ba-umount makes shared /dev binds private before unmounting, so the phone keeps its /dev/pts.
    if [ -f "$CHROOT_SCRIPTS/ba-umount.sh" ]; then
        for c in blackarch kali alpine parrot; do
            CHROOT=$c sh "$CHROOT_SCRIPTS/ba-umount.sh" --force >/dev/null 2>&1 &
        done
    fi
    wait
    # Kali's image stays mounted at the NetHunter path after ba-umount; drop it too.
    umount /data/local/nhsystem/kali-arm64 2>/dev/null || umount -l /data/local/nhsystem/kali-arm64 2>/dev/null || true
    for l in $(losetup -a 2>/dev/null | awk -F: '/\/data\/local\/chroots\//{print $1}'); do
        losetup -d "$l" 2>/dev/null || true
    done
    # Image files go even if something is still mounted (the data is released with the loop
    # device); the trees are deleted with delete_tree, which skips anything still mounted.
    for img in /data/local/chroots/*.img /data/local/chroots/*.img.*; do
        [ -f "$img" ] && rm -f "$img"
    done
    delete_tree /data/local/chroots
    delete_tree /data/local/nhsystem
    mkdir -p /data/local/chroots && chmod 700 /data/local/chroots
    delete_tree /data/user/0/org.froggerpro.ryuheart/files/proot
    delete_tree /data/user/0/org.froggerpro.ryuheart/cache/proot-tmp
    # Wipe RyuHeart engagement records, session traces, and KaeruOSINT casebook on duress.
    rm -f /data/user/0/org.froggerpro.ryuheart/shared_prefs/redteam.xml \
          /data/user/0/org.froggerpro.ryuheart/shared_prefs/quick.xml \
          /data/user/0/org.froggerpro.osint/files/casebook.enc \
          /data/user/0/org.froggerpro.osint/files/casebook.enc.tmp \
          /data/user/0/org.froggerpro.osint/files/casebook.txt 2>/dev/null || true
    delete_tree /data/media/0/Download/kaeru-lab
    dark_tmp_wipe
}

# Lock an unlocked LUKS2 USB backup drive (/mnt/kaeru-backup, mapper kaeru_backup) if present.
close_usb_backup_drive() {
    if is_mounted /mnt/kaeru-backup; then
        umount /mnt/kaeru-backup 2>/dev/null || umount -l /mnt/kaeru-backup 2>/dev/null || true
    fi
    if [ -e /dev/mapper/kaeru_backup ] || [ -e /dev/block/mapper/kaeru_backup ]; then
        cryptsetup --disable-locks close kaeru_backup 2>/dev/null || dmctl delete kaeru_backup 2>/dev/null || true
    fi
    rmdir /mnt/kaeru-backup 2>/dev/null || true
}

# Duress: the destructive part, as fast as possible. Profiles and compartments (Private Space,
# Labs, Dark), containers and vaults are wiped in parallel.
duress_wipe() {
    log "DURESS: wiping profiles, compartments, containers and vaults..."
    [ -x /system_ext/bin/kaeru-compartment ] && /system_ext/bin/kaeru-compartment wipe-all >/dev/null 2>&1 &
    duress_wipe_containers &
    close_usb_backup_drive &
    if [ "$(cat "$STATE_DIR/duress_shred_vaults" 2>/dev/null)" = "1" ]; then
        [ -x /system_ext/bin/kaeru-vault ] && /system_ext/bin/kaeru-vault shred-all >/dev/null 2>&1 &
    else
        [ -x /system_ext/bin/kaeru-vault ] && /system_ext/bin/kaeru-vault close-all >/dev/null 2>&1 &
    fi
    wait
    sync
    log "DURESS: wipe complete."
}

# Burn and the full duress wipe: kaeru-burn erases Android and the Linux system, then factory
# resets. It calls back "burn-containers" for the containers.
full_burn() {
    burn_tool=/system_ext/bin/kaeru-burn
    if [ ! -f "$burn_tool" ] && [ "$(getprop ro.kaeru.release_hardened)" != 1 ]; then
        burn_tool=/data/local/kaeru/kaeru-burn
    fi
    [ -f "$burn_tool" ] || die "kaeru-burn is not installed; nothing was erased"
    sh "$burn_tool" run "$@"
}

# Panic / Burn: destroy all ephemeral dark artifacts, stop Tor/X11, clear clipboard, lock down.
burn_session() {
    log "BURN initiated..."
    tor_stop >/dev/null 2>&1 || true
    # Parrot's own Tor/AnonSurf: pkill above ends the process, this also drops its marker chain
    # and state file so status does not report it running after the burn.
    parrot_tor stop >/dev/null 2>&1 || true
    # Stop Termux:X11 servers.
    for f in /proc/[0-9]*/cmdline; do
        [ -r "$f" ] || continue
        line=""
        read -r line < "$f" 2>/dev/null || [ -n "$line" ] || continue
        case "$line" in
            tx11-*) p=${f#/proc/}; kill -9 "${p%/cmdline}" 2>/dev/null || true ;;
        esac
    done
    am broadcast -a com.termux.x11.ACTION_STOP -p com.termux.x11 >/dev/null 2>&1 || true
    dark_overlay_umount all >/dev/null 2>&1 || true
    dark_tmp_wipe
    close_usb_backup_drive >/dev/null 2>&1 || true
    # Close vaults, or cryptographically shred all LUKS2 vault headers when duress_shred_vaults=1.
    # Delegate to `kaeru-vault shred-all` so vault path/extension (`.luks`) stay single-sourced.
    if [ "$(cat "$STATE_DIR/duress_shred_vaults" 2>/dev/null)" = "1" ]; then
        if [ -x /system_ext/bin/kaeru-vault ]; then
            /system_ext/bin/kaeru-vault shred-all || log "BURN: WARNING: kaeru-vault shred-all reported errors."
        elif [ -d "$STATE_DIR/vaults" ]; then
            shredded=0
            failed=0
            for vimg in "$STATE_DIR/vaults"/*.luks; do
                [ -f "$vimg" ] || continue
                if dd if=/dev/urandom of="$vimg" bs=1048576 count=16 conv=notrunc >/dev/null 2>&1; then
                    sync
                    rm -f "$vimg" 2>/dev/null || failed=$((failed + 1))
                    shredded=$((shredded + 1))
                else
                    failed=$((failed + 1))
                fi
            done
            if [ "$shredded" -gt 0 ]; then
                sm fstrim >/dev/null 2>&1 || true
                log "BURN: shredded $shredded LUKS2 vault header(s)."
            elif [ "$failed" -eq 0 ]; then
                log "BURN: no LUKS2 vaults found to shred."
            fi
            [ "$failed" -eq 0 ] || log "BURN: WARNING: failed to shred $failed LUKS2 vault(s)."
        fi
    else
        [ -x /system_ext/bin/kaeru-vault ] && /system_ext/bin/kaeru-vault close-all >/dev/null 2>&1 || true
    fi
    [ -x /system_ext/bin/kaeru-compartment ] && /system_ext/bin/kaeru-compartment wipe-ephemeral >/dev/null 2>&1 || true
    [ -x /system_ext/bin/kaeru-glyph ] && /system_ext/bin/kaeru-glyph cue burn || true
    # Clear Android clipboard. This build's ClipboardService has no shell command (`cmd clipboard`
    # prints "No shell command implementation" and exits 0-ish), so call
    # IClipboard.clearPrimaryClip(pkg, attributionTag, userId, deviceId) = binder transaction 3.
    cmd clipboard clear >/dev/null 2>&1 || true
    service call clipboard 3 s16 android s16 kaeru i32 0 i32 0 >/dev/null 2>&1 || true
    cmd bluetooth_manager disable 2>/dev/null || svc bluetooth disable 2>/dev/null || true
    svc nfc disable 2>/dev/null || true
    settings put secure location_mode 0 2>/dev/null || true
    set_mode hardened --unmount-chroots-force
    # Lock the screen.
    input keyevent 223 2>/dev/null || input keyevent 26 2>/dev/null || true
    log "BURN complete: RAM workspaces wiped, Tor/X11 stopped, Hardened mode active, device locked."
}

# External RF adapter helpers (never touch internal wlan0 unless explicitly intended by user).
rf_monitor() {
    iface="$1"; state="$2"
    valid_iface "$iface" || die "invalid interface name '$iface'"
    [ -d "/sys/class/net/$iface" ] || die "interface $iface not found"
    # Look for iw before taking the interface down: stopping halfway left Wi-Fi switched off.
    case "$state" in on|off) command -v iw >/dev/null 2>&1 || die "iw not found on host; run monitor mode inside chroot" ;; esac
    case "$state" in
        on)
            ip link set "$iface" down || die "cannot bring $iface down"
            iw dev "$iface" set type monitor || { ip link set "$iface" up; die "iw set monitor failed on $iface"; }
            ip link set "$iface" up || die "cannot bring $iface up"
            log "$iface set to monitor mode."
            ;;
        off)
            ip link set "$iface" down || die "cannot bring $iface down"
            iw dev "$iface" set type managed || { ip link set "$iface" up; die "iw set managed failed on $iface"; }
            ip link set "$iface" up || die "cannot bring $iface up"
            log "$iface set to managed mode."
            ;;
        *)
            die "usage: kaeru-mode rf-monitor <iface> <on|off>"
            ;;
    esac
}

rf_mac() {
    iface="$1"
    valid_iface "$iface" || die "invalid interface name '$iface'"
    [ -d "/sys/class/net/$iface" ] || die "interface $iface not found"
    # Generate a locally-administered unicast MAC (bit 1 set, bit 0 cleared in first octet).
    b=$(od -An -N5 -tx1 /dev/urandom | tr -d ' \n')
    # Format 10 hex chars into 5 octets cleanly.
    o1=$(echo "$b" | cut -c1-2)
    o2=$(echo "$b" | cut -c3-4)
    o3=$(echo "$b" | cut -c5-6)
    o4=$(echo "$b" | cut -c7-8)
    o5=$(echo "$b" | cut -c9-10)
    mac="02:$o1:$o2:$o3:$o4:$o5"
    ip link set "$iface" down || die "cannot bring $iface down"
    ip link set dev "$iface" address "$mac" || { ip link set "$iface" up; die "MAC change failed on $iface"; }
    ip link set "$iface" up || true
    log "$iface MAC randomized -> $mac"
}

# USB ConfigFS gadget inspection & safe switching (matches init.froggerpro.usb.rc).
usb_status() {
    g="/config/usb_gadget/g1"
    if [ ! -d "$g" ]; then
        echo "usb_gadget=unavailable"
        return 0
    fi
    udc=$(cat "$g/UDC" 2>/dev/null)
    funcs=""
    for f in "$g/configs/b.1/"*; do
        [ -L "$f" ] || continue
        funcs="$funcs $(basename "$f")"
    done
    echo "usb_udc=${udc:-none}"
    echo "usb_funcs=$(echo "$funcs" | sed 's/^ //')"
    echo "usb_sys_config=$(getprop sys.usb.config 2>/dev/null)"
    serials=""
    for d in /dev/ttyUSB* /dev/ttyACM*; do
        [ -e "$d" ] && serials="$serials $d"
    done
    echo "usb_serial=$(echo "$serials" | sed 's/^ //')"
}

usb_gadget_set() {
    profile="$1"; iso="${2:-}"
    g="/config/usb_gadget/g1"
    [ -d "$g" ] || die "ConfigFS gadget $g not present"
    udc=$(getprop sys.usb.controller 2>/dev/null)
    [ -n "$udc" ] || udc=$(ls /sys/class/udc 2>/dev/null | head -n 1)
    [ -n "$udc" ] || die "no UDC controller found"

    adb_ok=0
    cur_mode=$(cat "$MODE_FILE" 2>/dev/null)
    if [ "$(settings get global adb_enabled 2>/dev/null)" = "1" ] && [ "$cur_mode" != "hardened" ] && [ "$cur_mode" != "dark" ]; then
        adb_ok=1
    fi

    case "$profile" in
        default)
            # Hand control back to Android's USB HAL without silently re-enabling ADB.
            echo "" > "$g/UDC" 2>/dev/null || true
            for f in "$g/configs/b.1/"*; do [ -L "$f" ] && rm -f "$f"; done
            if [ "$adb_ok" = 1 ]; then
                setprop sys.usb.config "mtp,adb" 2>/dev/null || setprop sys.usb.config "adb" 2>/dev/null || true
            else
                setprop sys.usb.config "mtp" 2>/dev/null || setprop sys.usb.config "none" 2>/dev/null || true
            fi
            log "USB gadget restored to Android default (adb=$adb_ok)."
            ;;
        rndis)
            rndis_cfg="rndis"
            [ "$adb_ok" = 1 ] && rndis_cfg="rndis,adb"
            setprop sys.usb.config "$rndis_cfg" 2>/dev/null || {
                echo "" > "$g/UDC" 2>/dev/null || true
                for f in "$g/configs/b.1/"*; do [ -L "$f" ] && rm -f "$f"; done
                ln -sf "$g/functions/rndis.rndis" "$g/configs/b.1/f1"
                echo "$udc" > "$g/UDC"
            }
            log "USB gadget -> RNDIS Ethernet."
            ;;
        ecm)
            echo "" > "$g/UDC" 2>/dev/null || true
            for f in "$g/configs/b.1/"*; do [ -L "$f" ] && rm -f "$f"; done
            ln -sf "$g/functions/ecm.usb0" "$g/configs/b.1/f1"
            echo "$udc" > "$g/UDC"
            log "USB gadget -> CDC ECM Ethernet (usb0)."
            ;;
        hid)
            echo "" > "$g/UDC" 2>/dev/null || true
            for f in "$g/configs/b.1/"*; do [ -L "$f" ] && rm -f "$f"; done
            # Configure standard boot keyboard descriptor on hid.0.
            echo 1 > "$g/functions/hid.0/protocol" 2>/dev/null || true
            echo 1 > "$g/functions/hid.0/subclass" 2>/dev/null || true
            echo 8 > "$g/functions/hid.0/report_length" 2>/dev/null || true
            printf '\x05\x01\x09\x06\xa1\x01\x05\x07\x19\xe0\x29\xe7\x15\x00\x25\x01\x75\x01\x95\x08\x81\x02\x95\x01\x75\x08\x81\x03\x95\x05\x75\x01\x05\x08\x19\x01\x29\x05\x91\x02\x95\x01\x75\x03\x91\x03\x95\x06\x75\x08\x15\x00\x25\x65\x05\x07\x19\x00\x29\x65\x81\x00\xc0' \
                > "$g/functions/hid.0/report_desc" 2>/dev/null || true
            ln -sf "$g/functions/hid.0" "$g/configs/b.1/f1"
            echo "$udc" > "$g/UDC"
            log "USB gadget -> HID Keyboard (/dev/hidg0)."
            ;;
        mass_storage)
            [ -n "$iso" ] && [ -f "$iso" ] || die "specify an existing .iso/.img file path"
            # Only images the user put in shared storage: this runs as root, so without the check
            # any root-readable file (vault containers, chroot images, keys) could be exported.
            iso=$(readlink -f "$iso") || die "cannot resolve $iso"
            case "$iso" in
                /data/media/*|/storage/emulated/*|/mnt/user/*) ;;
                *) die "image must be in shared storage (e.g. /sdcard/Download), not $iso" ;;
            esac
            case "$iso" in
                *.iso|*.ISO|*.img|*.IMG) ;;
                *) die "only .iso or .img files can be exported" ;;
            esac
            echo "" > "$g/UDC" 2>/dev/null || true
            for f in "$g/configs/b.1/"*; do [ -L "$f" ] && rm -f "$f"; done
            # Read-only is mandatory: never fall through to a writable LUN.
            echo 1 > "$g/functions/mass_storage.0/lun.0/ro" 2>/dev/null
            [ "$(cat "$g/functions/mass_storage.0/lun.0/ro" 2>/dev/null)" = 1 ] \
                || die "could not make the mass-storage LUN read-only; refusing to export $iso"
            echo 1 > "$g/functions/mass_storage.0/lun.0/removable" 2>/dev/null || true
            echo "$iso" > "$g/functions/mass_storage.0/lun.0/file" || die "cannot attach $iso to mass_storage.0"
            ln -sf "$g/functions/mass_storage.0" "$g/configs/b.1/f1"
            echo "$udc" > "$g/UDC"
            log "USB gadget -> Mass Storage (RO: $iso)."
            ;;
        *)
            die "usage: kaeru-mode usb-gadget <default|rndis|ecm|hid|mass_storage> [iso_path]"
            ;;
    esac
}

# Boot-time cleanup & baseline kernel hardening.
boot_init() {
    mkdir -p "$STATE_DIR"
    chmod 700 "$STATE_DIR"
    # On release-hardened builds, purge any leftover adb-readable lastkmsg logs from earlier dev boots.
    if [ "$(getprop ro.kaeru.release_hardened 2>/dev/null)" = "1" ]; then
        rm -rf /data/misc/frogger_lastkmsg 2>/dev/null || true
    fi
    # Amnesic guarantee: always drop any leftover Dark state on boot.
    dark_overlay_umount all >/dev/null 2>&1 || true
    dark_tmp_wipe
    close_usb_backup_drive >/dev/null 2>&1 || true
    apply_baseline_sysctls
    # Privacy defaults: expose Lockdown in Power Menu; stop silent Wi-Fi/BLE background scans.
    settings put secure lockdown_in_power_menu 1 2>/dev/null || true
    [ "$(settings get global wifi_scan_always_enabled 2>/dev/null)" = "null" ] && \
        settings put global wifi_scan_always_enabled 0 2>/dev/null || true
    [ "$(settings get global ble_scan_always_enabled 2>/dev/null)" = "null" ] && \
        settings put global ble_scan_always_enabled 0 2>/dev/null || true
    # Use the NetworkStack overlay defaults; remove only overrides seeded by old builds.
    portal_clear_old_probe_overrides
    # Seed Material You (Monet) once to Ryū KaeruOS Emerald so the default wallpaper's crimson
    # dragon ring does not tint third-party Material You apps (e.g. KernelSU-Next) and SystemUI
    # salmon-pink on first boot. Marker ensures user theme changes in Wallpaper & Style persist.
    if [ ! -e "$STATE_DIR/monet-seeded" ]; then
        cur_theme=$(settings get secure theme_customization_overlay_packages 2>/dev/null || true)
        case "$cur_theme" in
            ""|"null"|*"\"color_source\":\"home_wallpaper\""*)
                settings put secure theme_customization_overlay_packages '{"android.theme.customization.color_source":"preset","android.theme.customization.system_palette":"3DDC84","android.theme.customization.accent_color":"3DDC84","android.theme.customization.theme_style":"TONAL_SPOT"}' 2>/dev/null || true
                ;;
        esac
        date '+%F %T' > "$STATE_DIR/monet-seeded" 2>/dev/null && chmod 600 "$STATE_DIR/monet-seeded" || true
    fi
    # Resume BFU / USB-lockdown watchdog if user enabled it in /data/local/kaeru/bfu.conf.
    # kaeru-bfu start hands the daemon to the init service kaeru_bfu; a background child of this
    # oneshot service would be killed with its cgroup as soon as boot-init exits.
    if [ -x /system_ext/bin/kaeru-bfu ] && [ -f "$STATE_DIR/bfu.conf" ]; then
        /system/bin/sh /system_ext/bin/kaeru-bfu start </dev/null >/dev/null 2>&1 || true
    fi
    # If SetupWizard recorded first-boot security selections that haven't been applied yet, apply them now.
    # Devices set up before the one-time marker existed: record that setup already happened.
    if [ "$(settings get secure kaeru_setup_applied 2>/dev/null)" = "1" ] && [ ! -e "$STATE_DIR/setup-applied" ]; then
        echo "before $(date '+%F %T') (migrated)" > "$STATE_DIR/setup-applied" 2>/dev/null && chmod 600 "$STATE_DIR/setup-applied"
    fi
    ran_setup=0
    if [ "$(settings get secure kaeru_setup_applied 2>/dev/null)" = "0" ]; then
        setup_apply >/dev/null 2>&1 && ran_setup=1 || true
    fi
    # Re-apply any per-app network sandbox blocks saved in /data/local/kaeru/net-blocked-apps.
    app_sandbox_reapply_net >/dev/null 2>&1 || true
    # Skip the previous-boot dark->hardened reset if setup_apply just applied the user's first-boot choice.
    if [ "$ran_setup" = "1" ]; then
        return 0
    fi
    # If previous mode was dark, boot back cleanly into hardened posture.
    # If previous mode was hardened, re-arm the inbound firewall on boot.
    # If Lab ran with the airgap armed, re-arm it: firewall rules do not survive a reboot, and an
    # analysis phone silently coming back online would defeat the airgap.
    prev=$(cat "$MODE_FILE" 2>/dev/null)
    prev_guard=$(cat "$GUARD_FILE" 2>/dev/null)
    case "$prev" in
        ops|lab)
            scans_restore || log "WARNING: could not restore background scanning preferences."
            ;;
    esac
    case "$prev" in
        ops|lab|hardened)
            dns_restore
            portal_restore || log "WARNING: could not restore captive portal detection."
            ;;
    esac
    if [ "$prev" = "dark" ]; then
        # Subshell: set_mode exits on failure, which would skip the fallback and the rest of boot.
        ( set_mode hardened ) >/dev/null 2>&1 || { echo "hardened" > "$MODE_FILE"; fw_hardened_on; }
    elif [ "$prev" = "hardened" ]; then
        fw_hardened_on
    elif [ "$prev" = "lab" ] && [ "$prev_guard" = "lab_airgap" ]; then
        fw_airgap on >/dev/null 2>&1 || true
    elif [ -z "$prev" ]; then
        echo "ops" > "$MODE_FILE"
        echo "off" > "$GUARD_FILE"
    else
        echo "off" > "$GUARD_FILE"
    fi
    # A failed RF entry can leave a snapshot without ever recording RF mode.
    case "$prev:$prev_guard" in
        lab:lab_airgap) ;;
        ops:*|lab:*)
            if rf_airplane_restore; then
                radios_restore || log "WARNING: could not restore all radio settings. Keeping the snapshot for retry."
            else
                log "WARNING: could not restore airplane mode. Keeping the snapshot for retry."
            fi
            ;;
    esac
}

# Apply initial security posture, BFU timeout, USB lockdown, and Glyph cues chosen in SetupWizard.
setup_apply() {
    mkdir -p "$STATE_DIR"
    chmod 700 "$STATE_DIR"

    # One-time: SetupWizard's choices are applied once per /data. Later triggers (sys.* is
    # settable by every system-UID app) must not be able to re-apply a weaker posture.
    if [ -e "$STATE_DIR/setup-applied" ]; then
        settings put secure kaeru_setup_applied 1 2>/dev/null || true
        setprop sys.kaeru.setup_apply 0 2>/dev/null || true
        log "setup-apply ignored: SetupWizard selections were already applied on $(cat "$STATE_DIR/setup-applied" 2>/dev/null)"
        return 0
    fi

    posture=$(settings get secure kaeru_setup_posture 2>/dev/null)
    case "$posture" in
        ops|hardened|dark|lab|rf) ;;
        *) posture="ops" ;;
    esac

    bfu_hours=$(settings get secure kaeru_setup_bfu_hours 2>/dev/null)
    case "$bfu_hours" in
        ""|*[!0-9]*) bfu_hours=18 ;;
    esac
    [ "$bfu_hours" -le 168 ] 2>/dev/null || bfu_hours=18

    usb_lock=$(settings get secure kaeru_setup_usb_lockdown 2>/dev/null)
    glyph_on=$(settings get secure kaeru_setup_glyph_cues 2>/dev/null)

    if [ -x /system_ext/bin/kaeru-bfu ]; then
        /system_ext/bin/kaeru-bfu set-hours "$bfu_hours" >/dev/null 2>&1 || true
        if [ "$usb_lock" = "0" ]; then
            /system_ext/bin/kaeru-bfu usb-lockdown off >/dev/null 2>&1 || true
        else
            /system_ext/bin/kaeru-bfu usb-lockdown on >/dev/null 2>&1 || true
        fi
    fi

    if [ -x /system_ext/bin/kaeru-glyph ]; then
        if [ "$glyph_on" = "0" ]; then
            /system_ext/bin/kaeru-glyph disable >/dev/null 2>&1 || true
        else
            /system_ext/bin/kaeru-glyph enable >/dev/null 2>&1 || true
        fi
    fi

    if [ "$posture" = "ops" ]; then
        echo "ops" > "$MODE_FILE"
        [ -x /system_ext/bin/kaeru-glyph ] && /system_ext/bin/kaeru-glyph cue frog >/dev/null 2>&1 || true
    else
        set_mode "$posture" >/dev/null 2>&1 || echo "$posture" > "$MODE_FILE"
    fi

    date '+%F %T' > "$STATE_DIR/setup-applied"
    chmod 600 "$STATE_DIR/setup-applied"
    settings put secure kaeru_setup_applied 1 2>/dev/null || true
    setprop sys.kaeru.setup_apply 0 2>/dev/null || true
    log "Applied SetupWizard selections: posture=$posture bfu=${bfu_hours}h usb_lockdown=${usb_lock:-1} glyph=${glyph_on:-1}"
}

# SELinux guard (runs as the kaeru_selinux_guard service from boot_completed).
# Any switch to Permissive that selinux-switch did not authorize for this boot (its marker
# /data/adb/selinux-switch/permissive-boot holds the current boot_id) is reverted at once, logged
# and reported once per boot. Typical source: NetHunter's CompatCheckService (setenforce 0).
SELINUX_MARKER="/data/adb/selinux-switch/permissive-boot"
SELINUX_GUARD_LOG="$STATE_DIR/selinux-guard.log"
INTRUSION_DIR="$STATE_DIR/intrusion"
INTRUSION_EVENTS="boot_integrity adb_exposure adb_root selinux_restored selinux_restore_failed \
system_mount root_grants ksu_modules adb_keys ld_preload accessibility notification_listener \
device_admin input_method always_on_vpn proxy_hijack private_dns user_ca new_user setuid_tmp \
instrumentation net_listener unknown_apk_sources guard_restored guard_restore_failed"
INTRUSION_BASE="$INTRUSION_DIR/baseline"
INTRUSION_HIST="$INTRUSION_DIR/history.log"

intrusion_severity() {
    case "$1" in
        selinux_restore_failed|adb_root|system_mount|root_grants|ksu_modules|ld_preload|instrumentation|device_admin|user_ca|setuid_tmp|guard_restore_failed)
            echo "CRITICAL" ;;
        selinux_restored|adb_exposure|adb_keys|accessibility|notification_listener|proxy_hijack|private_dns|net_listener|always_on_vpn|new_user|unknown_apk_sources|guard_restored)
            echo "HIGH" ;;
        *)
            echo "INFO" ;;
    esac
}

record_intrusion() {
    # One record and alert per signal per boot (unless acknowledged). Store boot_id, detail, timestamp.
    [ -n "$boot_id" ] || return 0
    event_file="$INTRUSION_DIR/$1"
    ack_file="$INTRUSION_DIR/$1.ack"
    if [ -f "$event_file" ] && read -r event_boot < "$event_file" && [ "$event_boot" = "$boot_id" ]; then
        return 0
    fi
    if [ -f "$ack_file" ] && [ "$(cat "$ack_file" 2>/dev/null)" = "$boot_id" ]; then
        return 0
    fi
    now_ts=$(date '+%Y-%m-%d %H:%M:%S' 2>/dev/null || echo "unknown")
    sev=$(intrusion_severity "$1")
    (umask 077; printf '%s\n' "$boot_id" "$2" "$now_ts" > "$event_file.tmp.$$") &&
        mv -f "$event_file.tmp.$$" "$event_file" || return 1
    # Append bounded cross-boot audit trail (last 150 events).
    (umask 077; printf '%s|%s|%s|%s\n' "$now_ts" "$sev" "$1" "$2" >> "$INTRUSION_HIST") 2>/dev/null || true
    if [ -f "$INTRUSION_HIST" ] && [ "$(wc -l < "$INTRUSION_HIST" 2>/dev/null || echo 0)" -gt 180 ]; then
        (umask 077; tail -n 150 "$INTRUSION_HIST" > "$INTRUSION_HIST.tmp.$$" && mv -f "$INTRUSION_HIST.tmp.$$" "$INTRUSION_HIST") 2>/dev/null || true
    fi
    # Pulse hardware Glyph Matrix on CRITICAL/HIGH alerts (skip boot_integrity to avoid boot noise).
    if [ "$1" != "boot_integrity" ] && [ "$sev" != "INFO" ] && [ -x /system_ext/bin/kaeru-glyph ]; then
        /system_ext/bin/kaeru-glyph cue warn >/dev/null 2>&1 || true
    fi
    /system/bin/log -p w -t kaeru-intrusion "[$sev][$1] $2" 2>/dev/null || true
}

post_pending_intrusions() {
    [ -n "$boot_id" ] && [ "$(getprop sys.user.0.ce_available)" = true ] || return 0
    for signal in $INTRUSION_EVENTS; do
        pending="$INTRUSION_DIR/$signal"
        [ -f "$pending" ] || continue
        {
            IFS= read -r pending_boot && IFS= read -r pending_message
        } < "$pending" || continue
        [ "$pending_boot" = "$boot_id" ] || continue
        receipt="$pending.notified"
        [ "$(cat "$receipt" 2>/dev/null)" != "$boot_id" ] || continue
        # Android resolves the posting UID to an installed package. Use the shell UID.
        KAERU_ALERT_TAG="kaeru_$signal" KAERU_ALERT_TEXT="$pending_message" \
            /system/bin/su -p 2000 -c 'exec /system/bin/cmd notification post -u 0 -S bigtext -t "Ryū KaeruOS security alert" "$KAERU_ALERT_TAG" "$KAERU_ALERT_TEXT"' \
            >/dev/null 2>&1 || continue
        (umask 077; printf '%s\n' "$boot_id" > "$receipt.tmp.$$") && mv -f "$receipt.tmp.$$" "$receipt"
    done
}

boot_integrity_degraded() {
    case "$(getprop ro.boot.verifiedbootstate)" in
        orange|red) return 0 ;;
    esac
    [ "$(getprop ro.boot.vbmeta.device_state)" = unlocked ] ||
        [ "$(getprop ro.boot.flash.locked)" = 0 ] ||
        [ "$(getprop ro.boot.veritymode)" = disabled ]
}

monitor_debugging() {
    # User build properties alone do not establish the daemon's runtime privilege.
    for adb_pid in $(pidof adbd 2>/dev/null); do
        if awk '/^Uid:/ { root = ($3 == 0); exit } END { exit !root }' \
            "/proc/$adb_pid/status" 2>/dev/null; then
            record_intrusion adb_root "The Android debugging daemon is running as root."
            break
        fi
    done
    case "$(cat "$MODE_FILE" 2>/dev/null)" in
        hardened|dark) ;;
        *) return 0 ;;
    esac
    adb_listener=$(adb_net_listener)
    adb_tls_port=$(getprop service.adb.tls.port)
    case ",$(getprop sys.usb.state)," in *,adb,*) adb_usb_active=1 ;; *) adb_usb_active=0 ;; esac
    if [ "$(settings get global adb_enabled 2>/dev/null)" = 1 ] ||
        [ "$(settings get global adb_wifi_enabled 2>/dev/null)" = 1 ] ||
        [ "$adb_usb_active" = 1 ] ||
        [ -n "$adb_listener" ] ||
        [ "${adb_tls_port:-0}" -gt 0 ] 2>/dev/null; then
        record_intrusion adb_exposure "ADB is enabled while Dark or Hardened mode is active."
    fi
}

# ---- Foothold monitoring -----------------------------------------------------------------------
# Watches the places spyware and attackers use to persist or gain reach, beyond ADB and SELinux.
# List signals keep a baseline: the first sight is stored silently, and any later change records an
# alert naming what was added, then becomes the new baseline. "persist" baselines survive reboots
# (a change made while the phone was off is still caught); "boot" baselines restart every boot.

intrusion_text() {
    # One line of safe characters for the event file, the log and the notification.
    printf '%s' "$*" | tr '\n\r\t' '   ' | tr -cd 'A-Za-z0-9 ._/,:;=()+@-' | cut -c1-300
}

watch_list() {
    wl_sig=$1; wl_label=$2; wl_cur=$3; wl_scope=${4:-persist}; wl_show=${5:-1}
    [ -n "$boot_id" ] || return 0
    mkdir -p "$INTRUSION_BASE" && chmod 700 "$INTRUSION_BASE" || return 0
    wl_base="$INTRUSION_BASE/$wl_sig"
    wl_new=$(printf '%s\n' "$wl_cur" | sed '/^[[:space:]]*$/d' | sort -u)
    if [ "$wl_scope" = boot ]; then
        wl_base="$wl_base.boot"
        wl_bb=""
        read -r wl_bb 2>/dev/null < "$wl_base" || true
        if [ "$wl_bb" != "$boot_id" ]; then
            (umask 077; { printf '%s\n' "$boot_id"; printf '%s\n' "$wl_new"; } > "$wl_base.tmp.$$") &&
                mv -f "$wl_base.tmp.$$" "$wl_base"
            return 0
        fi
        wl_old=$(sed 1d "$wl_base")
    else
        if [ ! -f "$wl_base" ]; then
            (umask 077; printf '%s\n' "$wl_new" > "$wl_base.tmp.$$") && mv -f "$wl_base.tmp.$$" "$wl_base"
            return 0
        fi
        wl_old=$(cat "$wl_base")
    fi
    [ "$wl_new" = "$wl_old" ] && return 0
    (umask 077; printf '%s\n' "$wl_old" > "$wl_base.old.$$")
    wl_added=$(printf '%s\n' "$wl_new" | sed '/^$/d' | grep -vxF -f "$wl_base.old.$$" | head -n 3 | tr '\n' ' ')
    rm -f "$wl_base.old.$$"
    if [ "$wl_show" = 1 ] && [ -n "$wl_added" ]; then
        record_intrusion "$wl_sig" "$(intrusion_text "$wl_label added: $wl_added")"
    elif [ -n "$wl_added" ]; then
        record_intrusion "$wl_sig" "$(intrusion_text "$wl_label changed.")"
    fi
    # A removal alone is not an alert, but it still moves the baseline.
    if [ "$wl_scope" = boot ]; then
        (umask 077; { printf '%s\n' "$boot_id"; printf '%s\n' "$wl_new"; } > "$wl_base.tmp.$$") &&
            mv -f "$wl_base.tmp.$$" "$wl_base" || rm -f "$wl_base.tmp.$$"
    else
        (umask 077; printf '%s\n' "$wl_new" > "$wl_base.tmp.$$") &&
            mv -f "$wl_base.tmp.$$" "$wl_base" || rm -f "$wl_base.tmp.$$"
    fi
}

secure_list() {
    # Colon-separated Settings.Secure list, one component per line, without IME subtypes.
    v=$(settings get secure "$1" 2>/dev/null)
    [ "$v" = null ] && v=""
    printf '%s' "$v" | tr ':' '\n' | cut -d';' -f1
}

public_listeners() {
    # "port uid" for every TCP socket listening on a non-loopback address.
    for t in /proc/net/tcp /proc/net/tcp6; do
        [ -r "$t" ] || continue
        awk 'function hex(s,   i, n) {
                n = 0
                for (i = 1; i <= length(s); i++) n = n * 16 + index("0123456789ABCDEF", toupper(substr(s, i, 1))) - 1
                return n
            }
            NR > 1 && $4 == "0A" {
            split($2, a, ":"); addr = a[1]; port = a[2]
            if (addr == "0100007F" || addr == "00000000000000000000000001000000" ||
                addr == "0000000000000000FFFF00000100007F") next
            printf "%d uid%s\n", hex(port), $8
        }' "$t" 2>/dev/null
    done
}

monitor_footholds() {
    # $1 = full: also run the Settings and package-state checks (every few samples).
    # Code or config mounted over the read-only system partitions after boot.
    watch_list system_mount "Mount over a system partition" \
        "$(awk '$2 ~ /^\/(system|system_ext|product|vendor|odm)(\/|$)/ { print $2 " " $3 }' /proc/mounts 2>/dev/null)" boot
    # Root managers' grant lists (KernelSU allowlist, Magisk database).
    rg=""
    for f in /data/adb/ksu/.allowlist /data/adb/magisk.db; do
        [ -f "$f" ] && rg="$rg$(sha256sum "$f" 2>/dev/null | cut -d' ' -f1) $f
"
    done
    watch_list root_grants "Root access grants" "$rg" persist 0
    # KernelSU / Magisk modules and boot scripts (common root persistence vectors).
    km=$(
        for d in /data/adb/modules/*; do
            [ -d "$d" ] || continue
            [ -f "$d/disable" ] && continue
            echo "mod:$(basename "$d")"
        done
        for d in /data/adb/service.d /data/adb/post-fs-data.d; do
            [ -d "$d" ] || continue
            for s in "$d"/*; do
                [ -f "$s" ] && echo "script:$(basename "$d")/$(basename "$s")"
            done
        done
    )
    watch_list ksu_modules "Root module or boot script" "$km" persist 1
    # Authorized ADB RSA host keys (silent persistent USB debugging trust).
    ak=$(
        for f in /data/misc/adb/adb_keys /adb_keys; do
            [ -f "$f" ] || continue
            while IFS= read -r kline; do
                [ -n "$kline" ] || continue
                fp=$(printf '%s' "$kline" | sha256sum 2>/dev/null | cut -c1-16)
                host=$(printf '%s' "$kline" | awk '{ print $2 }')
                echo "${fp}:${host:-unknown}"
            done < "$f"
        done
    )
    watch_list adb_keys "Authorized ADB host key" "$ak" persist 1
    # Dynamic linker preload files (process-wide shared library injection).
    for ldp in /etc/ld.so.preload /system/etc/ld.so.preload; do
        if [ -s "$ldp" ]; then
            record_intrusion ld_preload "$(intrusion_text "Non-empty dynamic preload file: $ldp")"
        fi
    done
    # setuid/setgid files dropped in the world-writable scratch directory.
    suid=$(find /data/local/tmp -xdev -type f \( -perm -4000 -o -perm -2000 \) 2>/dev/null | head -n 3 | tr '\n' ' ')
    [ -n "$suid" ] && record_intrusion setuid_tmp "$(intrusion_text "setuid or setgid file in /data/local/tmp: $suid")"
    # Dynamic instrumentation (Frida server by name or on its default ports 27042/27043).
    pidof frida-server frida re.frida.server >/dev/null 2>&1 &&
        record_intrusion instrumentation "Frida instrumentation server detected."
    awk '$4 == "0A" && ($2 ~ /:69A2$/ || $2 ~ /:69A3$/) { f = 1 } END { exit !f }' /proc/net/tcp /proc/net/tcp6 2>/dev/null &&
        record_intrusion instrumentation "Frida instrumentation server detected."
    # New ports open to the network while Dark or Hardened mode is active.
    case "$(cat "$MODE_FILE" 2>/dev/null)" in
        hardened|dark) watch_list net_listener "Network listener" "$(public_listeners)" boot ;;
    esac
    [ "$1" = full ] || return 0
    watch_list accessibility "Accessibility service" "$(secure_list enabled_accessibility_services)"
    watch_list notification_listener "Notification listener" "$(secure_list enabled_notification_listeners)"
    watch_list input_method "Keyboard" "$(secure_list enabled_input_methods)"
    vpn=$(settings get secure always_on_vpn_app 2>/dev/null); [ "$vpn" = null ] && vpn=""
    watch_list always_on_vpn "Always-on VPN" "$vpn"
    # Global HTTP proxy & Private DNS changes (MITM / DNS hijack detection).
    px=$(settings get global http_proxy 2>/dev/null)
    case "$px" in ""|null|:0) px="" ;; esac
    watch_list proxy_hijack "Global HTTP proxy" "$px"
    pd_mode=$(settings get global private_dns_mode 2>/dev/null); [ "$pd_mode" = null ] && pd_mode=""
    pd_host=$(settings get global private_dns_specifier 2>/dev/null); [ "$pd_host" = null ] && pd_host=""
    pd_cur=""
    [ -n "$pd_mode" ] && pd_cur="${pd_mode}:${pd_host}"
    watch_list private_dns "Private DNS configuration" "$pd_cur"
    watch_list device_admin "Device admin or owner" \
        "$( { grep -o 'admin name="[^"]*"' /data/system/device_policies.xml 2>/dev/null | cut -d'"' -f2
              ls /data/system/device_owner*.xml 2>/dev/null; } )"
    watch_list user_ca "User CA certificate" "$(ls /data/misc/user/*/cacerts-added/ 2>/dev/null | grep -v ':$')"
    # Exclude intentional Kaeru Dark/Lab compartment UIDs from new_user alerts.
    known_dark="$STATE_DIR/dark-users"
    users_cur=$(
        for u in $(ls /data/system/users 2>/dev/null | grep -E '^[0-9]+$'); do
            if [ -f "$known_dark" ] && grep -qx "$u" "$known_dark" 2>/dev/null; then
                continue
            fi
            echo "user $u"
        done
    )
    watch_list new_user "User or work profile" "$users_cur"
    # Apps newly granted REQUEST_INSTALL_PACKAGES (sideload dropper staging).
    unk=$(cmd appops query-op --user 0 REQUEST_INSTALL_PACKAGES allow 2>/dev/null | sort -u)
    watch_list unknown_apk_sources "Install-unknown-apps grant" "$unk"
}

# The security monitor (selinux_guard) is an init service on our ROM. On other rooted phones, where
# RyuHeart's Takeover installs this script, it runs as a plain background process instead.
MONITOR_PID="$STATE_DIR/intrusion.pid"
MONITOR_SELF="$0"
MONITOR_SHELL=/system/bin/sh

# Prints the pid of the monitor started by `intrusion start`. A leftover number that now belongs to
# another program does not count.
monitor_process() {
    monitor_pid=$(cat "$MONITOR_PID" 2>/dev/null)
    case "$monitor_pid" in ""|*[!0-9]*) return 1 ;; esac
    tr '\0' ' ' < "/proc/$monitor_pid/cmdline" 2>/dev/null | grep -q ' selinux-guard 30 $' || return 1
    echo "$monitor_pid"
}

# Prints running or stopped (or init's own word while the service changes state).
monitor_state() {
    monitor_service=$(getprop init.svc.kaeru_selinux_guard 2>/dev/null)
    if [ -n "$monitor_service" ]; then
        echo "$monitor_service"
    elif monitor_process >/dev/null; then
        echo running
    else
        echo stopped
    fi
}

intrusion_monitor() {
    case "${1:-status}" in
        status) echo "intrusion_monitor=$(monitor_state)" ;;
        start|stop)
            if [ -n "$(getprop init.svc.kaeru_selinux_guard 2>/dev/null)" ]; then
                setprop "ctl.$1" kaeru_selinux_guard || die "could not $1 the security monitor"
                return 0
            fi
            if [ "$1" = stop ]; then
                monitor_old=$(monitor_process) && { kill "$monitor_old" || die "could not stop the security monitor"; }
                rm -f "$MONITOR_PID"
                return 0
            fi
            monitor_process >/dev/null && return 0
            mkdir -p "$STATE_DIR" && chmod 700 "$STATE_DIR"
            setsid "$MONITOR_SHELL" "$MONITOR_SELF" selinux-guard 30 </dev/null >/dev/null 2>&1 &
            echo "$!" > "$MONITOR_PID"
            sleep 1
            monitor_process >/dev/null || { rm -f "$MONITOR_PID"; die "the security monitor ended right after starting"; }
            ;;
        *) die "usage: kaeru-mode intrusion <start|stop|status>" ;;
    esac
}

print_intrusion_status() {
    read -r status_boot_id < /proc/sys/kernel/random/boot_id 2>/dev/null || status_boot_id=""
    status_events=""
    if [ -n "$status_boot_id" ]; then
        for event in $INTRUSION_EVENTS; do
            if [ -f "$INTRUSION_DIR/$event" ] &&
                read -r event_boot < "$INTRUSION_DIR/$event" &&
                [ "$event_boot" = "$status_boot_id" ]; then
                status_events="${status_events:+$status_events }$event"
            fi
        done
    fi
    echo "intrusion_monitor=$(monitor_state)"
    echo "intrusion_events=$status_events"
    hist_n=0
    [ -f "$INTRUSION_HIST" ] && hist_n=$(wc -l < "$INTRUSION_HIST" 2>/dev/null | tr -d ' ')
    echo "intrusion_history_count=${hist_n:-0}"
    for event in $status_events; do
        echo "intrusion_detail_$event=$(sed -n 2p "$INTRUSION_DIR/$event" 2>/dev/null)"
        echo "intrusion_time_$event=$(sed -n 3p "$INTRUSION_DIR/$event" 2>/dev/null)"
    done
}

intrusion_ack() {
    target="${1:-all}"
    read -r boot_id < /proc/sys/kernel/random/boot_id 2>/dev/null || boot_id=""
    [ -d "$INTRUSION_DIR" ] || mkdir -p "$INTRUSION_DIR" && chmod 700 "$INTRUSION_DIR"
    if [ "$target" = "all" ]; then
        for ev in $INTRUSION_EVENTS; do
            rm -f "$INTRUSION_DIR/$ev" "$INTRUSION_DIR/$ev.notified"
            [ -n "$boot_id" ] && (umask 077; printf '%s\n' "$boot_id" > "$INTRUSION_DIR/$ev.ack")
        done
        log "Acknowledged all active intrusion alerts for this boot."
        return 0
    fi
    found=0
    for ev in $INTRUSION_EVENTS; do
        [ "$ev" = "$target" ] && found=1 && break
    done
    [ "$found" = 1 ] || die "unknown intrusion signal '$target'"
    rm -f "$INTRUSION_DIR/$target" "$INTRUSION_DIR/$target.notified"
    [ -n "$boot_id" ] && (umask 077; printf '%s\n' "$boot_id" > "$INTRUSION_DIR/$target.ack")
    log "Acknowledged intrusion alert '$target' for this boot."
}

intrusion_reset_baselines() {
    read -r boot_id < /proc/sys/kernel/random/boot_id 2>/dev/null || boot_id=""
    rm -rf "$INTRUSION_BASE"
    for ev in $INTRUSION_EVENTS; do
        rm -f "$INTRUSION_DIR/$ev" "$INTRUSION_DIR/$ev.notified" "$INTRUSION_DIR/$ev.ack"
    done
    mkdir -p "$INTRUSION_DIR" "$INTRUSION_BASE" && chmod 700 "$INTRUSION_DIR" "$INTRUSION_BASE"
    monitor_footholds full
    log "Intrusion baselines re-snapshotted and active alerts cleared."
}

intrusion_history() {
    [ -f "$INTRUSION_HIST" ] || return 0
    tail -n 40 "$INTRUSION_HIST"
}

intrusion_remediate() {
    target="${1:-}"
    case "$target" in
        adb_exposure|adb_root)
            settings put global adb_enabled 0 2>/dev/null || true
            settings put global adb_wifi_enabled 0 2>/dev/null || true
            close_adb_net_listener
            intrusion_ack "$target"
            log "Remediation: disabled USB & wireless ADB."
            ;;
        proxy_hijack)
            settings put global http_proxy :0 2>/dev/null || true
            settings delete global http_proxy 2>/dev/null || true
            settings delete global global_http_proxy_host 2>/dev/null || true
            settings delete global global_http_proxy_port 2>/dev/null || true
            intrusion_ack proxy_hijack
            log "Remediation: cleared global HTTP proxy."
            ;;
        selinux_restored|selinux_restore_failed)
            echo 1 > /sys/fs/selinux/enforce 2>/dev/null || die "could not enforce SELinux"
            intrusion_ack "$target"
            log "Remediation: SELinux Enforcing restored."
            ;;
        setuid_tmp)
            find /data/local/tmp -xdev -type f \( -perm -4000 -o -perm -2000 \) -exec chmod a-s {} + 2>/dev/null || true
            intrusion_ack setuid_tmp
            log "Remediation: stripped SUID/SGID bits in /data/local/tmp."
            ;;
        *)
            die "no automated remediation for '$target' (inspect in Android Settings or acknowledge)"
            ;;
    esac
}
# One debugging-exposure check, started by init the moment adbd or the ADB ports change
# (kaeru_intrusion_check), so ADB exposure is recorded without waiting for the next sample.
intrusion_check() {
    [ -d "$INTRUSION_DIR" ] || return 0   # the guard has not initialized this boot yet
    read -r boot_id < /proc/sys/kernel/random/boot_id 2>/dev/null || boot_id=""
    monitor_debugging
    monitor_footholds full
    post_pending_intrusions
}

# Firewall guard watch. netd or a root tool can drop our rules while Hardened, Dark or the Lab
# airgap is on; until now only `status` noticed. Put them back and report it.
# Waits for boot-init, which owns the rules until it has written $FW_BOOT_READY.
FW_BOOT_READY="$STATE_DIR/guard-boot-ready"
FW_WATCH_DELAY=3

fw_hold_present() {
    iptables -w -C OUTPUT -j KAERU_HOLD 2>/dev/null || ip6tables -w -C OUTPUT -j KAERU_HOLD 2>/dev/null
}

fw_guard_watch() {
    local want posture
    [ -n "$boot_id" ] && [ "$(cat "$FW_BOOT_READY" 2>/dev/null)" = "$boot_id" ] || return 0
    want=$(cat "$GUARD_FILE" 2>/dev/null)
    posture=$(cat "$MODE_FILE" 2>/dev/null)
    case "$want" in
        hardened|dark_tor|lab_airgap)
            guard_rules_active "$want" && ! fw_hold_present && return 0 ;;
        *)
            fw_hold_present || return 0 ;;
    esac
    # A mode switch rewrites these rules too: act only if nothing has moved after a pause.
    sleep "$FW_WATCH_DELAY"
    [ "$(cat "$GUARD_FILE" 2>/dev/null)" = "$want" ] || return 0
    [ "$(cat "$MODE_FILE" 2>/dev/null)" = "$posture" ] || return 0
    case "$want" in
        hardened|dark_tor|lab_airgap)
            if guard_rules_active "$want"; then
                # The guard stands; only a hold from an interrupted change is left over.
                fw_hold_present && fw_hold off
                return 0
            fi ;;
        *)
            fw_hold_present || return 0
            # Outside Dark a leftover hold just keeps the phone offline.
            if [ "$posture" != dark ]; then fw_hold off; return 0; fi
            want=dark_tor ;;
    esac
    if (
        case "$want" in
            hardened) fw_hardened_on ;;
            dark_tor) fw_tor_guard on ;;
            lab_airgap) fw_airgap on ;;
        esac
    ) >/dev/null 2>&1; then
        record_intrusion guard_restored "The $want firewall rules were removed while active. They were restored."
    else
        # Keep it marked as wanted so the next sample tries again.
        [ "$(cat "$MODE_FILE" 2>/dev/null)" = "$posture" ] && echo "$want" > "$GUARD_FILE"
        record_intrusion guard_restore_failed "The $want firewall rules were removed and could not be restored."
    fi
}

selinux_guard() {
    interval="${1:-30}"
    case "$interval" in ""|*[!0-9]*) interval=30 ;; esac
    [ "$interval" -ge 1 ] || interval=1
    mkdir -p "$STATE_DIR"; chmod 700 "$STATE_DIR"
    read -r boot_id < /proc/sys/kernel/random/boot_id 2>/dev/null || boot_id=""
    mkdir -p "$INTRUSION_DIR" && chmod 700 "$INTRUSION_DIR" || die "cannot initialize intrusion records"
    if boot_integrity_degraded; then
        record_intrusion boot_integrity "Bootloader is unlocked or Verified Boot integrity checks are degraded."
    fi
    count=0
    tick=0
    while :; do
        monitor_debugging
        # Settings/package checks every 4th sample (2 minutes at the default interval).
        if [ $((tick % 4)) -eq 0 ]; then
            monitor_footholds full
            # The idle-reboot / USB-lock watchdog is a oneshot service; start it again if it died.
            [ -x /system_ext/bin/kaeru-bfu ] && /system_ext/bin/kaeru-bfu start >/dev/null 2>&1
        else
            monitor_footholds
        fi
        fw_guard_watch
        tick=$((tick + 1))
        enf=""
        read -r enf < /sys/fs/selinux/enforce 2>/dev/null || true
        if [ "$enf" = "0" ]; then
            marker=""
            read -r marker < "$SELINUX_MARKER" 2>/dev/null || true
            if [ -n "$boot_id" ] && [ "$marker" = "$boot_id" ]; then
                :   # authorized with the selinux-switch password for this boot
            elif echo 1 > /sys/fs/selinux/enforce 2>/dev/null &&
                [ "$(cat /sys/fs/selinux/enforce 2>/dev/null)" = 1 ]; then
                count=$((count + 1))
                echo "$(date '+%F %T') re-enforced unauthorized Permissive (#$count this boot)" >> "$SELINUX_GUARD_LOG"
                /system/bin/log -t kaeru-selinux-guard "re-enforced unauthorized Permissive (#$count)" 2>/dev/null || true
                if [ "$count" -eq 1 ]; then
                    [ -x /system_ext/bin/kaeru-glyph ] && /system_ext/bin/kaeru-glyph cue warn >/dev/null 2>&1
                fi
                record_intrusion selinux_restored "SELinux switched to Permissive without authorization. Enforcing was restored."
            else
                record_intrusion selinux_restore_failed "SELinux switched to Permissive without authorization and recovery failed."
            fi
        fi
        post_pending_intrusions
        sleep "$interval"
    done
}

# USB adapter auto-load (runs as the kaeru_usb_autoload service from boot_completed).
# Android's ueventd does not modprobe on hotplug, so an external Wi-Fi card, Bluetooth dongle,
# USB-serial bridge (Flipper, Proxmark, UART) or USB Ethernet adapter did nothing until insmod.
# Each newly attached, driverless USB interface is matched against modules.alias (glob, the
# same matching modprobe uses), restricted to the adapter drivers below, and only that module is
# loaded (modprobe by name, so dependencies come along). Policy:
#   - never while the phone is locked (a device plugged into a locked phone waits for unlock)
#   - posture default: on in ops/lab/rf, off in hardened/dark; override with
#     kaeru-mode usb-autoload-set on|off|auto ($STATE_DIR/usb_autoload)
# Device-supplied strings (modalias, product) are only glob-matched or sanitized, never run.
USB_AUTOLOAD_FILE="$STATE_DIR/usb_autoload"
USB_AUTOLOAD_LOG="$STATE_DIR/usb-autoload.log"
USB_MOD_DIRS="/vendor_dlkm/lib/modules /system_dlkm/lib/modules"
USB_ADAPTER_MODULES="88XXau rtl8xxxu rtw88_8822bu rtw88_8821cu rtw88_8723du mt7921u mt76x0u mt76x2u mt7601u mt7663u ath9k_htc carl9170 rt2800usb rt73usb rt2500usb rtl8187 btusb cp210x ch341 ftdi_sio pl2303 cdc_acm r8152 ax88179_178a cdc_ether cdc_ncm gs_usb"

usb_autoload_enabled() {
    want=$(cat "$USB_AUTOLOAD_FILE" 2>/dev/null)
    case "$want" in
        on) return 0 ;;
        off) return 1 ;;
    esac
    case "$(cat "$MODE_FILE" 2>/dev/null)" in
        hardened|dark) return 1 ;;
    esac
    return 0
}

# Only the current user's line counts: `dumpsys trust` lists every user, and a Private Space or a
# background Lab/Dark compartment is locked even while the phone is in use.
usb_phone_locked() {
    trust_out=$(dumpsys trust 2>/dev/null)
    cur_user=$(printf '%s\n' "$trust_out" | sed 's/".*"//' | grep -m 1 -F '(current)')
    case "${cur_user:-$trust_out}" in
        *deviceLocked=1*) return 0 ;;
        *deviceLocked=0*) return 1 ;;
    esac
    policy_out=$(dumpsys window policy 2>/dev/null)
    [ -n "$policy_out" ] || return 0   # no answer (framework restarting): treat as locked
    printf '%s\n' "$policy_out" | grep -qE 'showing=true|isKeyguardLocked=true|mShowingLockscreen=true'
}

usb_clean() { printf '%s' "$1" | tr -cd 'A-Za-z0-9 ._+()-' | cut -c1-48; }

# Build $USB_ALIAS_TABLE (alias lines of the allowed adapter drivers only) and $USB_DIRARGS.
USB_ALIAS_TABLE="$STATE_DIR/usb-alias.table"
usb_alias_table() {
    mkdir -p "$STATE_DIR"; chmod 700 "$STATE_DIR"
    rx=$(echo "$USB_ADAPTER_MODULES" | tr ' ' '|')
    : > "$USB_ALIAS_TABLE"
    USB_DIRARGS=""
    for d in $USB_MOD_DIRS; do
        [ -f "$d/modules.alias" ] || continue
        USB_DIRARGS="$USB_DIRARGS -d $d"
        grep -E "^alias usb:[^ ]+ ($rx)\$" "$d/modules.alias" >> "$USB_ALIAS_TABLE" 2>/dev/null
    done
    chmod 600 "$USB_ALIAS_TABLE"
}

# Print the allowed module for one modalias (empty if none).
usb_resolve() {
    while read -r _ pat m; do
        # shellcheck disable=SC2254  # pat is a modules.alias glob, matched on purpose
        case "$1" in $pat) echo "$m"; return 0 ;; esac
    done < "$USB_ALIAS_TABLE"
    return 1
}

# Read-only: show what usb-autoload would do, for attached devices or a given modalias.
usb_autoload_check() {
    usb_alias_table
    echo "allowed alias patterns: $(wc -l < "$USB_ALIAS_TABLE")"
    echo "auto-load: $(cat "$USB_AUTOLOAD_FILE" 2>/dev/null || echo auto), $(usb_autoload_enabled && echo active || echo inactive) in posture $(cat "$MODE_FILE" 2>/dev/null)"
    if [ $# -gt 0 ]; then
        for ma in "$@"; do echo "$ma -> $(usb_resolve "$ma" || echo '(no allowed driver)')"; done
        return 0
    fi
    for i in /sys/bus/usb/devices/*:*; do
        [ -r "$i/modalias" ] || continue
        ma=$(cat "$i/modalias" 2>/dev/null); dev="${i%:*}"
        drv=$( [ -e "$i/driver" ] && basename "$(readlink "$i/driver")" )
        echo "${i##*/} $(cat "$dev/idVendor" 2>/dev/null):$(cat "$dev/idProduct" 2>/dev/null) $(usb_clean "$(cat "$dev/product" 2>/dev/null)") bound=${drv:-none} would_load=$(usb_resolve "$ma" || echo -)"
    done
}

usb_autoload() {
    interval="${1:-10}"
    case "$interval" in ""|*[!0-9]*) interval=10 ;; esac
    [ "$interval" -ge 1 ] || interval=1
    usb_alias_table
    seen=""
    while :; do
        present=""
        for i in /sys/bus/usb/devices/*:*; do
            [ -r "$i/modalias" ] || continue
            # Fast-path: avoid reading modalias or forking when interface already has a driver
            # and we have no seen entries to prune.
            if [ -e "$i/driver" ] && [ -z "$seen" ]; then
                continue
            fi
            ma=""
            read -r ma < "$i/modalias" 2>/dev/null || continue
            key="$i|$ma"
            present="$present $key"
            [ -e "$i/driver" ] && continue
            case " $seen " in *" $key "*) continue ;; esac
            usb_autoload_enabled || continue
            usb_phone_locked && continue          # retried after unlock
            seen="$seen $key"
            mod=$(usb_resolve "$ma") || continue
            lsmod 2>/dev/null | grep -q "^$mod " && continue
            dev="${i%:*}"
            id="$(cat "$dev/idVendor" 2>/dev/null):$(cat "$dev/idProduct" 2>/dev/null)"
            name=$(usb_clean "$(cat "$dev/manufacturer" 2>/dev/null) $(cat "$dev/product" 2>/dev/null)")
            before=""
            for n in /sys/class/net/*; do before="$before ${n##*/}"; done
            # shellcheck disable=SC2086  # USB_DIRARGS is a list of -d options
            if modprobe $USB_DIRARGS "$mod" >/dev/null 2>&1; then
                sleep 1
                new=""
                for n in /sys/class/net/*; do
                    n=${n##*/}
                    case " $before " in *" $n "*) ;; *) new="$new $n" ;; esac
                done
                msg="$id ${name:-USB device} -> $mod${new:+ (${new# })}"
                echo "$(date '+%F %T') loaded $msg" >> "$USB_AUTOLOAD_LOG"
                /system/bin/log -t kaeru-usb-autoload "loaded $msg" 2>/dev/null || true
                cmd notification post -S bigtext -t "USB adapter ready" "kaeru_usb_$mod" "$msg" >/dev/null 2>&1 || true
            else
                echo "$(date '+%F %T') FAILED $id ${name:-USB device} -> $mod" >> "$USB_AUTOLOAD_LOG"
            fi
        done
        # Forget devices that were unplugged, so re-plugging loads again after an rmmod.
        keep=""
        for k in $seen; do case " $present " in *" $k "*) keep="$keep $k" ;; esac; done
        seen="$keep"
        sleep "$interval"
    done
}

usb_autoload_set() {
    case "$1" in
        on|off) echo "$1" > "$USB_AUTOLOAD_FILE"; chmod 600 "$USB_AUTOLOAD_FILE" ;;
        auto) rm -f "$USB_AUTOLOAD_FILE" ;;
        *) die "usage: kaeru-mode usb-autoload-set on|off|auto" ;;
    esac
    log "USB adapter auto-load: $1 (now $(usb_autoload_enabled && echo active || echo inactive) in posture $(cat "$MODE_FILE" 2>/dev/null))"
}

print_status() {
    mode=$(cat "$MODE_FILE" 2>/dev/null)
    [ -n "$mode" ] || mode="ops"
    guard=$(cat "$GUARD_FILE" 2>/dev/null)
    [ -n "$guard" ] || guard="off"

    if [ "$guard" != off ] && ! guard_rules_active "$guard"; then
        guard=off
    fi

    tor_running=0
    pgrep -x tor >/dev/null 2>&1 && tor_running=1
    dark_tmp=0
    is_mounted "$DARK_TMP" && dark_tmp=1
    ovl=""
    is_mounted "$DARK_OVL/kali/merged" && ovl="$ovl kali"
    is_mounted "$DARK_OVL/blackarch/merged" && ovl="$ovl blackarch"
    is_mounted "$DARK_OVL/alpine/merged" && ovl="$ovl alpine"
    is_mounted "$DARK_OVL/parrot/merged" && ovl="$ovl parrot"
    anonsurf=$(anonsurf_status 2>/dev/null)

    ifaces=""
    for p in /sys/class/net/*; do
        n=$(basename "$p")
        case "$n" in
            wlan*|rndis*|usb*|eth*|tun*|wg*) ifaces="$ifaces $n" ;;
        esac
    done

    echo "mode=$mode"
    echo "guard=$guard"
    echo "selinux=$(getenforce 2>/dev/null)"
    echo "tor_running=$tor_running"
    echo "frida_server_running=$(pgrep -x frida-server >/dev/null 2>&1 && echo 1 || echo 0)"
    echo "anonsurf=$anonsurf"
    echo "dark_tmp=$dark_tmp"
    echo "dark_overlays=$(echo "$ovl" | sed 's/^ //')"
    echo "adb_usb=$(settings get global adb_enabled 2>/dev/null)"
    echo "adb_wifi=$(settings get global adb_wifi_enabled 2>/dev/null)"
    echo "adb_tcp=$(adb_net_listener)"
    echo "bluetooth=$(settings get global bluetooth_on 2>/dev/null)"
    echo "location=$(settings get secure location_mode 2>/dev/null)"
    echo "airplane=$(settings get global airplane_mode_on 2>/dev/null)"
    echo "dns_mode=$(settings get global private_dns_mode 2>/dev/null)"
    echo "dns_host=$(settings get global private_dns_specifier 2>/dev/null)"
    echo "proxy=$(settings get global http_proxy 2>/dev/null)"
    echo "vpn=$(settings get secure always_on_vpn_app 2>/dev/null)"
    echo "kptr=$(cat /proc/sys/kernel/kptr_restrict 2>/dev/null)"
    echo "dmesg_restrict=$(cat /proc/sys/kernel/dmesg_restrict 2>/dev/null)"
    echo "tiocsti=$(cat /proc/sys/dev/tty/legacy_tiocsti 2>/dev/null)"
    echo "sysctl_failed=$(cat "$STATE_DIR/sysctl-failed" 2>/dev/null)"
    echo "sysctl_na=$(cat "$STATE_DIR/sysctl-na" 2>/dev/null)"
    echo "selinux_enforce=$(cat /sys/fs/selinux/enforce 2>/dev/null)"
    echo "selinux_reenforced=$( [ -f "$SELINUX_GUARD_LOG" ] && wc -l < "$SELINUX_GUARD_LOG" || echo 0)"
    print_intrusion_status
    echo "usb_autoload=$(cat "$USB_AUTOLOAD_FILE" 2>/dev/null || echo auto):$(usb_autoload_enabled && echo active || echo inactive)"
    echo "usb_autoload_last=$(tail -n 1 "$USB_AUTOLOAD_LOG" 2>/dev/null | cut -c21-)"
    echo "ifaces=$(echo "$ifaces" | sed 's/^ //')"
    usb_status
}

require_root
ensure_global_ns "$@"

cmd="${1:-status}"
shift || true
case "$cmd" in
    status)              print_status ;;
    set)                 set_mode "$@" ;;
    tor-start)           tor_start "$@" ;;
    tor-stop)            tor_stop ;;
    tor-newnym)          tor_newnym ;;
    tor-guard)
        if [ "$1" = on ] && [ "$(cat "$GUARD_FILE" 2>/dev/null)" = lab_airgap ]; then
            die "turn off the Lab airgap before enabling the Tor guard"
        fi
        fw_tor_guard "$@"
        ;;
    anonsurf-status)     anonsurf_status ;;
    parrot-tor)          parrot_tor "$@" ;;
    airgap)              fw_airgap "$@" ;;
    dark-overlay-mount)  dark_overlay_mount "$@" ;;
    dark-overlay-enter)  dark_overlay_enter "$@" ;;
    dark-overlay-umount) dark_overlay_umount "$@" ;;
    rf-monitor)          rf_monitor "$@" ;;
    rf-mac)              rf_mac "$@" ;;
    usb-status)          usb_status ;;
    usb-gadget)          usb_gadget_set "$@" ;;
    burn)
        # Run the burn in its own session and wait for it: if the caller is killed halfway (the
        # app's su timeout, the app being stopped), the burn still finishes instead of leaving
        # vaults open and the screen unlocked.
        setsid sh "$0" burn-now &
        wait $!
        ;;
    burn-now)
        # Burn wipes everything, Linux included: lock USB, then kaeru-burn.
        log "BURN: full wipe."
        setprop sys.usb.config none 2>/dev/null || true
        { [ -x /system_ext/bin/kaeru-bfu ] && /system_ext/bin/kaeru-bfu usb-lockdown on >/dev/null 2>&1; } &
        [ -x /system_ext/bin/kaeru-glyph ] && /system_ext/bin/kaeru-glyph cue burn >/dev/null 2>&1 &
        full_burn
        ;;
    burn-containers)
        # A step of kaeru-burn. The USB backup drive is only locked, never erased.
        close_usb_backup_drive
        duress_wipe_containers
        ;;
    duress-exec)
        setprop sys.kaeru.duress_burn 0 2>/dev/null || true
        # Refuse to execute a burn unless a duress credential is actually configured.
        [ -f /data/system/kaeru_duress.hash ] || exit 0
        # USB first, so nothing can be pulled off the phone while the wipe runs. The slow
        # Java-side USB calls run alongside the wipe.
        setprop sys.usb.config none 2>/dev/null || true
        { [ -x /system_ext/bin/kaeru-bfu ] && /system_ext/bin/kaeru-bfu usb-lockdown on >/dev/null 2>&1
          svc usb setFunctions none 2>/dev/null; cmd usb enable-usb-data false 2>/dev/null; } &
        # Default: wipe everything (off only if the user turned it off in RyuHeart).
        if [ "$(cat "$STATE_DIR/duress_factory_reset" 2>/dev/null)" != "0" ]; then
            full_burn --silent
            exit 0
        fi
        duress_wipe
        if [ "$(cat "$STATE_DIR/duress_reboot" 2>/dev/null)" = "1" ]; then
            # A reboot clears RAM, Tor, X11 and the clipboard and evicts the FBE keys, so the
            # rest of the burn (minutes of Java calls and the firewall rebuild) is skipped.
            setprop sys.powerctl reboot,kaeru_duress 2>/dev/null || reboot
        else
            burn_session
        fi
        ;;
    duress)
        [ -x /system_ext/bin/kaeru-duress ] || die "kaeru-duress not installed"
        /system_ext/bin/kaeru-duress "$@"
        ;;
    net-compat)
        sub="${1:-status}"
        [ $# -gt 0 ] && shift
        case "$sub" in
            status)
                for k in $NETC_KEYS; do
                    v=$(getprop "persist.kaeru.$k" 2>/dev/null); echo "$k=${v:-1}"
                done
                echo "dns_saved=$([ -f "$DNS_SAVED" ] && echo 1 || echo 0)"
                echo "ims_ifaces=$(ims_ifaces | tr '\n' ' ' | sed 's/ $//')"
                ;;
            refresh)
                net_compat_refresh ;;
            dns-restore|dark-ims|hardened-ims)
                k="netc_$(echo "$sub" | tr '-' '_')"
                case "${1:-}" in
                    on|1)  setprop "persist.kaeru.$k" 1; log "$sub switch ON." ;;
                    off|0) setprop "persist.kaeru.$k" 0; log "$sub switch OFF." ;;
                    *) die "usage: kaeru-mode net-compat $sub <on|off>" ;;
                esac
                # Firewall switches take effect now if their guard is active.
                [ "$k" != netc_dns_restore ] && net_compat_refresh
                ;;
            *) die "usage: kaeru-mode net-compat <status|refresh|dns-restore|dark-ims|hardened-ims> [on|off]" ;;
        esac
        ;;
    exploit-prot)
        sub="${1:-status}"
        [ $# -gt 0 ] && shift
        case "$sub" in
            status)
                v=$(getprop persist.kaeru.disable_jit 2>/dev/null); echo "jit_disabled=${v:-0}"
                v=$(getprop persist.kaeru.restrict_dcl 2>/dev/null); echo "dcl_restricted=${v:-0}"
                v=$(getprop persist.kaeru.heap_zero_init 2>/dev/null); echo "heap_zero_init=${v:-1}"
                v=$(getprop persist.native_debug 2>/dev/null); echo "native_debug=${v:-0}"
                ;;
            jit)
                case "${1:-}" in
                    off|disable|0) setprop persist.kaeru.disable_jit 1; log "ART JIT disabled for newly launched apps." ;;
                    on|enable|1)   setprop persist.kaeru.disable_jit 0; log "ART JIT enabled." ;;
                    *) die "usage: kaeru-mode exploit-prot jit <on|off>" ;;
                esac ;;
            dcl)
                case "${1:-}" in
                    strict|on|1)   setprop persist.kaeru.restrict_dcl 1; log "Strict DCL (trusted OAT only) enabled." ;;
                    normal|off|0)  setprop persist.kaeru.restrict_dcl 0; log "Strict DCL disabled." ;;
                    *) die "usage: kaeru-mode exploit-prot dcl <strict|normal>" ;;
                esac ;;
            # Both are read by the zygote (patch 0026) each time an app starts.
            zero-init)
                case "${1:-}" in
                    on|1)  setprop persist.kaeru.heap_zero_init 1; log "Native heap zero-init enabled for newly launched apps." ;;
                    off|0) setprop persist.kaeru.heap_zero_init 0; log "Native heap zero-init disabled for newly launched 32-bit apps. 64-bit apps use hardened_malloc, which always zeroes freed memory." ;;
                    *) die "usage: kaeru-mode exploit-prot zero-init <on|off>" ;;
                esac ;;
            native-debug)
                case "${1:-}" in
                    off|0) setprop persist.native_debug 0; log "Native debugging and shell profiling disabled for newly launched non-debuggable apps." ;;
                    on|1)  setprop persist.native_debug 1; log "Shell profiling allowed again for newly launched apps that opt in to it." ;;
                    *) die "usage: kaeru-mode exploit-prot native-debug <on|off>" ;;
                esac ;;
            apps)
                [ -f "$EXPLOIT_PROT_LIST" ] && cat "$EXPLOIT_PROT_LIST" || true ;;
            app)
                exploit_prot_app "${1:-}" "${2:-}" ;;
            *) die "usage: kaeru-mode exploit-prot <status|jit|dcl|zero-init|native-debug|apps|app> [value]" ;;
        esac
        ;;
    app-sandbox)
        sub="${1:-list}"
        [ $# -gt 0 ] && shift
        case "$sub" in
            list)    [ -f "$APP_NET_BLOCK_FILE" ] && cat "$APP_NET_BLOCK_FILE" || true ;;
            status)  app_sandbox_status "${1:-}" ;;
            net)     app_sandbox_net "${1:-}" "${2:-}" ;;
            sensors) app_sandbox_sensors "${1:-}" "${2:-}" ;;
            reapply) app_sandbox_reapply_net ;;
            *) die "usage: kaeru-mode app-sandbox <list|status <pkg>|net <pkg> <block|allow>|sensors <pkg> <block|allow>>" ;;
        esac
        ;;
    boot-init)
        # Hand the firewall to fw_guard_watch however boot_init ends.
        trap 'cat /proc/sys/kernel/random/boot_id > "$FW_BOOT_READY" 2>/dev/null' EXIT
        boot_init
        ;;
    setup-apply)         setup_apply ;;
    selinux-guard)       selinux_guard "$@" ;;
    intrusion)           intrusion_monitor "$@" ;;
    intrusion-check)     intrusion_check ;;
    intrusion-ack)       intrusion_ack "${1:-all}" ;;
    intrusion-reset-baselines) intrusion_reset_baselines ;;
    intrusion-history)   intrusion_history ;;
    intrusion-remediate) intrusion_remediate "${1:-}" ;;
    usb-autoload)        usb_autoload "$@" ;;
    usb-autoload-set)    usb_autoload_set "$@" ;;
    usb-autoload-check)  usb_autoload_check "$@" ;;
    *)                   die "unknown command '$cmd' (run with: status|set|tor-start|tor-stop|tor-newnym|tor-guard|anonsurf-status|parrot-tor|airgap|dark-overlay-*|rf-*|usb-*|burn|setup-apply|selinux-guard|intrusion|usb-autoload|usb-autoload-set|usb-autoload-check)" ;;
esac
