#!/usr/bin/env bash
# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: GPL-3.0-only
# With a VPN on, the VPN app's own connections go around its tunnel. kaeru-mode's rp_filter must let the
# answers in; with the strict value 1 no VPN or Tor app could connect. Uses Android's kind of routing
# rules in a throwaway network namespace.
set -euo pipefail
MODES_DIR=${MODES_DIR:-$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)}
export MODES_DIR

if [ "${1:-}" != inside ]; then
    command -v ip >/dev/null && command -v ping >/dev/null && unshare -Urn true 2>/dev/null \
        || { echo "SKIPPED: vpn-route-test (needs ip, ping and user namespaces)"; exit 0; }
    exec unshare -Urn "${BASH:-bash}" "$0" inside
fi

shipped() { sed -n "s/.*\"net\.ipv4\.conf\.$1\.rp_filter=\([0-9]\)\".*/\1/p" "$MODES_DIR/kaeru-mode.sh"; }
all=$(shipped all); new=$(shipped default)
[ -n "$all" ] && [ -n "$new" ] || { echo "FAIL: no rp_filter value found in kaeru-mode.sh" >&2; exit 1; }

unshare -n sleep 30 & net=$!
trap 'kill $net 2>/dev/null || true' EXIT
for _ in $(seq 50); do [ "$(readlink /proc/$net/ns/net)" != "$(readlink /proc/self/ns/net)" ] && break; sleep 0.05; done
peer() { nsenter -t "$net" -n "$@"; }
ip link set lo up
ip link add wlan0 type veth peer name up0
ip link set up0 netns "$net"
peer ip link set lo up
peer ip addr add 192.0.2.1/24 dev up0
peer ip addr add 198.51.100.1/32 dev lo
peer ip link set up0 up
ip addr add 192.0.2.2/24 dev wlan0
ip link set wlan0 up
ip link add tun0 type dummy
ip addr add 10.111.111.2/32 dev tun0
ip link set tun0 up
ip route add default dev tun0 table 200
ip route add 192.0.2.0/24 dev wlan0 table 100
ip route add default via 192.0.2.1 dev wlan0 src 192.0.2.2 table 100
# Android marks a VPN app's own connections; ping may not set marks, so here the interface picks them out.
ip rule add pref 12500 oif wlan0 lookup 100
ip rule add pref 13000 lookup 200

answers() { # <all> <interface>
    echo "$1" > /proc/sys/net/ipv4/conf/all/rp_filter
    echo "$2" > /proc/sys/net/ipv4/conf/wlan0/rp_filter
    ping -I wlan0 -c 2 -i 0.2 -W 1 198.51.100.1 >/dev/null 2>&1
}
answers 0 0 || { echo "FAIL: the test network itself does not work" >&2; exit 1; }
! answers 1 0 || { echo "FAIL: strict passed, so this test proves nothing" >&2; exit 1; }
answers "$all" 0 && answers "$all" "$new" \
    || { echo "FAIL: rp_filter all=$all default=$new drops the answers to a VPN app" >&2; exit 1; }
echo "vpn-route-test OK (rp_filter all=$all default=$new)"
