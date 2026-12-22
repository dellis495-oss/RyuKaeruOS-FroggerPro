# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: GPL-3.0-only
# kaeru-mode's firewall guards against real iptables. Run through run-host-tests.sh, which puts
# this in its own network namespace.
fails=0
check() { if [ "$2" = "$3" ]; then echo "ok   $1"; else echo "FAIL $1: expected '$3', got '$2'"; fails=$((fails + 1)); fi; }

[ "$(ip -o link | wc -l)" -le 1 ] || [ -n "$KAERU_TEST_ANY_NETNS" ] || { echo "refusing to run outside an empty network namespace"; exit 1; }
ip link set lo up
ip link add test0 type veth peer name test1 && ip link set test1 up && ip addr add 192.0.2.2/24 dev test0 && ip link set test0 up || exit 1
ip neigh add 192.0.2.1 lladdr 02:00:00:00:00:01 dev test0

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

# Send one packet to the clear network. The kernel counts it on test0 only if the rules let it out.
sent() { ip -s link show test0 | awk '/TX:/ { getline; print $2 }'; }
leaks() { _a=$(sent); ping -c 1 -W 0.05 -n 192.0.2.1 >/dev/null 2>&1; [ "$(sent)" -gt "$_a" ]; }
leak() { if leaks; then echo open; else echo blocked; fi; }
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

# Probe after every single rule change while an armed Dark guard is re-armed.
: > "$WORK/leaks"
iptables() { command iptables "$@"; _rc=$?; case " $* " in *" -S "*|*" -C "*) ;; *) leaks && echo "$*" >> "$WORK/leaks" ;; esac; return $_rc; }
fw_tor_guard on
unset -f iptables
check "no packet escapes while Dark is re-armed" "$(wc -l < "$WORK/leaks" | tr -d ' ')" 0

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
com.evil.app 10300"
trusted() { if tor_uid_trusted "$1"; then echo yes; else echo no; fi; }
check "chroot Tor user" "$(trusted 105)" yes
check "Orbot" "$(trusted 10200)" yes
check "Orbot in a second user" "$(trusted 1010200)" yes
check "app that names its process tor" "$(trusted 10300)" no
check "isolated process" "$(trusted 99001)" no

[ "$fails" = 0 ] && echo "PASS: firewall guards" || { echo "FAILED: $fails firewall check(s)"; exit 1; }
