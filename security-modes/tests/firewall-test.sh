# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: GPL-3.0-only
# kaeru-mode's firewall guards against real iptables. Run through run-host-tests.sh, which puts
# this in its own network namespace.
fails=0
check() { if [ "$2" = "$3" ]; then echo "ok   $1"; else echo "FAIL $1: expected '$3', got '$2'"; fails=$((fails + 1)); fi; }

[ "$(ip -o link | wc -l)" -le 1 ] || [ -n "$KAERU_TEST_ANY_NETNS" ] || { echo "refusing to run outside an empty network namespace"; exit 1; }
ip link set lo up
ip link add test0 type veth peer name test1 && ip link set test1 up && ip addr add 192.0.2.2/24 dev test0 && ip link set test0 up || exit 1
ip addr add 2001:db8::2/64 dev test0 nodad || exit 1
ip neigh add 192.0.2.1 lladdr 02:00:00:00:00:01 dev test0
ip neigh add 2001:db8::1 lladdr 02:00:00:00:00:01 dev test0

# A hotspot client: a second namespace that reaches the clear network through this one.
unshare -n sleep 600 & client=$!
trap 'kill "$client" 2>/dev/null' EXIT
while [ "$(readlink "/proc/$client/ns/net")" = "$(readlink /proc/self/ns/net)" ]; do sleep 0.01; done
in_client() { nsenter -t "$client" -n "$@"; }
ip link add hot0 type veth peer name hot1 && ip link set hot1 netns "$client" || exit 1
ip addr add 198.51.100.1/24 dev hot0 && ip addr add 2001:db8:1::1/64 dev hot0 nodad && ip link set hot0 up || exit 1
echo 1 > /proc/sys/net/ipv4/ip_forward && echo 1 > /proc/sys/net/ipv6/conf/all/forwarding || exit 1
in_client ip addr add 198.51.100.2/24 dev hot1 && in_client ip addr add 2001:db8:1::2/64 dev hot1 nodad &&
    in_client ip link set hot1 up || exit 1
hot_mac=$(cat /sys/class/net/hot0/address 2>/dev/null || true)
[ -n "$hot_mac" ] || hot_mac=$(ip -o link show hot0 | sed 's/.*link.ether \([^ ]*\).*/\1/')
in_client ip neigh add 198.51.100.1 lladdr "$hot_mac" dev hot1
in_client ip neigh add 2001:db8:1::1 lladdr "$hot_mac" dev hot1
in_client ip route add default via 198.51.100.1 && in_client ip -6 route add default via 2001:db8:1::1 || exit 1

sed '/^require_root$/,$d' "$MODES_DIR/kaeru-mode.sh" > "$WORK/mode-lib.sh"
. "$WORK/mode-lib.sh"
STATE_DIR="$WORK/fw"; mkdir -p "$STATE_DIR"
MODE_FILE="$STATE_DIR/mode"; GUARD_FILE="$STATE_DIR/guard"; FW_BOOT_READY="$STATE_DIR/ready"
FW_WATCH_DELAY=0
EVENTS=""; PKGS=""; TOR_PIDS=""
getprop() { :; }
dumpsys() { :; }
pm() { :; }
pgrep() { :; }
log() { :; }
record_intrusion() { EVENTS="$EVENTS $1"; }
pkg_uid() { printf '%s\n' "$PKGS" | awk -v p="$1" '$1==p {print $2; exit}'; }

# Send one ping of each kind to the clear network. Only those pings are counted, in a table the
# guards do not use and that a packet reaches only after they let it out. The interface's own
# counter also counts the kernel's IPv6 address checks, which made this test fail at random.
for bin in iptables ip6tables; do
    case $bin in iptables) echo="icmp --icmp-type"; hot=198.51.100.2 ;; *) echo="ipv6-icmp --icmpv6-type"; hot=2001:db8:1::2 ;; esac
    "$bin" -w -t mangle -A POSTROUTING -o test0 -s "$hot" -p $echo echo-request -j ACCEPT &&
        "$bin" -w -t mangle -A POSTROUTING -o test0 -p $echo echo-request -j ACCEPT || exit 1
done
sent() { for b in iptables ip6tables; do command "$b" -w -t mangle -nvxL POSTROUTING | awk 'NR > 2 { print $1 }'; done; }
# Prints which kinds got out: routed4, own4, routed6, own6.
leaks() {
    sent > "$WORK/sent0"
    ping -c 1 -W 0.05 -n 192.0.2.1 >/dev/null 2>&1 & p1=$!
    ping -c 1 -W 0.05 -n 2001:db8::1 >/dev/null 2>&1 & p2=$!
    in_client ping -c 1 -W 0.05 -n 192.0.2.1 >/dev/null 2>&1 & p3=$!
    in_client ping -c 1 -W 0.05 -n 2001:db8::1 >/dev/null 2>&1 & p4=$!
    wait $p1; wait $p2; wait $p3; wait $p4
    sent | paste "$WORK/sent0" - | awk 'BEGIN { split("routed4 own4 routed6 own6", k) } $2 > $1 { printf "%s%s", s, k[NR]; s = " " }'
}
leak() {
    l=$(leaks)
    case $l in "routed4 own4 routed6 own6") echo open ;; "") echo blocked ;; *) echo "open for $l only" ;; esac
}
# Run a guard change and probe after every single rule change. Prints how many let a packet out.
escapes() {
    : > "$WORK/leaks"
    iptables() { probed iptables "$@"; }
    ip6tables() { probed ip6tables "$@"; }
    "$@" >/dev/null 2>&1
    unset -f iptables ip6tables
    [ ! -s "$WORK/leaks" ] || sed 's/^/     open after: /' "$WORK/leaks" >&2
    wc -l < "$WORK/leaks" | tr -d ' '
}
probed() {
    command "$@"; _rc=$?
    case " $* " in *" -S "*|*" -C "*) return $_rc ;; esac
    _l=$(leaks); [ -z "$_l" ] || echo "$* ($_l)" >> "$WORK/leaks"
    return $_rc
}
active() { if guard_rules_active "$1"; then echo yes; else echo no; fi; }
hold() { if fw_hold_present; then echo yes; else echo no; fi; }

check "clear network is open without a guard" "$(leak)" open

echo ops > "$MODE_FILE"
fw_tor_guard on; check "Dark guard installs" "$(active dark_tor)" yes
echo dark > "$MODE_FILE"
check "Dark blocks the clear network" "$(leak)" blocked
check "no hold left after arming" "$(hold)" no
check "Dark blocks tethered IPv4" "$(iptables -S FORWARD | tail -n 1)" "-A FORWARD -j KAERU_NO_FWD"
check "Dark blocks tethered IPv6" "$(ip6tables -S FORWARD | tail -n 1)" "-A FORWARD -j KAERU_NO_FWD"

check "no packet escapes while Dark is re-armed" "$(escapes fw_tor_guard on)" 0
check "Dark stands after the re-arm" "$(active dark_tor)$(hold)$(leak)" yesnoblocked
# The watcher retries an interrupted arming while the hold is all that blocks.
fw_hold on; FW_HOLDING=0; iptables -F KAERU_DARK_OUT; ip6tables -F KAERU_DARK_OUT; iptables -F KAERU_NO_FWD; ip6tables -F KAERU_NO_FWD
check "no packet escapes while an interrupted arming is finished" "$(escapes fw_tor_guard on)" 0
fw_tor_guard on
check "no packet escapes from Dark to the airgap" "$(escapes fw_airgap on)" 0
fw_airgap on
check "no packet escapes while the airgap is re-armed" "$(escapes fw_airgap on)" 0
check "no packet escapes from the airgap back to Dark" "$(escapes fw_airgap off)" 0
fw_tor_guard on
# If the temporary block cannot be installed, the rules that protect now must stay.
ip6tables() { case " $* " in *" -I "*" KAERU_HOLD "*) return 1 ;; esac; command ip6tables "$@"; }
fw_tor_guard on 2>/dev/null; check "without a hold the standing Dark guard is kept" "$?$(active dark_tor)$(leak)" 1yesblocked
fw_airgap on 2>/dev/null; check "and the airgap does not replace it" "$?$(active dark_tor)$(leak)" 1yesblocked
unset -f ip6tables
fw_tor_guard on

app_sandbox_apply_uid_net 10123 block
check "a per-app block in front does not hide the guard" "$(active dark_tor)" yes

# Guard watcher
boot_id=test-boot
iptables -F KAERU_DARK_OUT
fw_guard_watch; check "watcher waits for boot-init" "$(active dark_tor)" no
echo "$boot_id" > "$FW_BOOT_READY"
fw_guard_watch; check "watcher restores a flushed Dark guard" "$(active dark_tor)" yes
check "restore is reported" "$EVENTS" " guard_restored"
EVENTS=""; fw_guard_watch; check "intact guard is left alone" "$EVENTS" ""
iptables -F OUTPUT; ip6tables -F OUTPUT
fw_guard_watch; check "watcher restores after a full OUTPUT flush" "$(active dark_tor)$(leak)" yesblocked

fw_hardened_on; echo hardened > "$MODE_FILE"
check "leaving Dark reopens outbound" "$(leak)" open
check "leaving Dark unblocks tethering" "$(iptables -S | grep -c NO_FWD)" 0
iptables -D INPUT -j KAERU_HARDENED_IN
fw_guard_watch; check "watcher restores Hardened" "$(active hardened)" yes

echo lab > "$MODE_FILE"; fw_airgap on; check "airgap" "$(active lab_airgap)$(leak)" yesblocked
echo ops > "$MODE_FILE"; fw_clear_all
check "Ops leaves no guard rules" "$(iptables -S | grep -cE 'KAERU_(DARK|HARD|AIR|NO_FWD|HOLD)')" 0
EVENTS=""; fw_guard_watch; check "watcher stays quiet in Ops" "$EVENTS$(leak)" open

# A guard change killed halfway leaves the hold behind.
fw_hold on; FW_HOLDING=0; check "hold blocks outbound" "$(leak)" blocked
fw_guard_watch; check "leftover hold is cleared outside Dark" "$(leak)" open
fw_hold on; FW_HOLDING=0; echo dark > "$MODE_FILE"; echo off > "$GUARD_FILE"
fw_guard_watch; check "interrupted Dark arming is finished, not opened" "$(active dark_tor)$(hold)$(leak)" yesnoblocked

# If the guard cannot be rebuilt in Dark mode the phone must stay offline.
ip6tables() { case " $* " in *" KAERU_DARK_OUT "*) return 1 ;; esac; command ip6tables "$@"; }
fw_tor_guard on 2>/dev/null; check "failed re-arm in Dark stays blocked" "$(hold)$(leak)" yesblocked
unset -f ip6tables
echo ops > "$MODE_FILE"; fw_clear_all; check "leaving Dark lifts the hold" "$(hold)$(leak)" noopen

# Tor UID trust
PKGS="org.torproject.android 10200
org.froggerpro.veil 10250
com.evil.app 10300"
trusted() { if tor_uid_trusted "$1"; then echo yes; else echo no; fi; }
check "chroot Tor user" "$(trusted 105)" yes
check "Orbot" "$(trusted 10200)" yes
check "Veil" "$(trusted 10250)" yes
check "Veil in a second user" "$(trusted 1010250)" yes
check "Orbot in a second user" "$(trusted 1010200)" yes
check "app that names its process tor" "$(trusted 10300)" no
check "isolated process" "$(trusted 99001)" no

[ "$fails" = 0 ] && echo "PASS: firewall guards" || { echo "FAILED: $fails firewall check(s)"; exit 1; }
