# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: GPL-3.0-only
# Lock detection and PID handling of kaeru-bfu, plus kaeru-mode's copy of the lock check.
# Run through run-host-tests.sh.
fails=0
check() { if [ "$2" = "$3" ]; then echo "ok   $1"; else echo "FAIL $1: expected '$3', got '$2'"; fails=$((fails + 1)); fi; }

# Load the functions only: everything above the root check at the bottom of each script.
sed '/^\[ "$(id -u)" = 0 \]/,$d' "$MODES_DIR/kaeru-bfu.sh" > "$WORK/bfu-lib.sh"
. "$WORK/bfu-lib.sh"
STATE_DIR="$WORK/state"; mkdir -p "$STATE_DIR"
PIDFILE="$STATE_DIR/bfu.pid"; SAVED_USB="$STATE_DIR/usb.saved"; PROC_DIR="$WORK/proc"

TRUST=""; POLICY=""; ADB=0; SETPROPS=""; KILLED=""
dumpsys() { case "$1" in trust) printf '%s\n' "$TRUST" ;; window) [ -z "$POLICY" ] || printf '%s\n' "$POLICY" ;; esac; }
settings() { echo "$ADB"; }
setprop() { SETPROPS="$SETPROPS $1=$2"; }
cmd() { :; }
svc() { :; }
kill() { KILLED="$KILLED $*"; }

owner_open=' User "Owner" (id=0, flags=0x4c13) (current): trustState=UNTRUSTED, trustManaged=0, deviceLocked=0'
owner_locked=' User "Owner" (id=0, flags=0x4c13) (current): trustState=UNTRUSTED, trustManaged=0, deviceLocked=1'
lab_locked=' User "Kaeru Lab" (id=10, flags=0x410): trustState=UNTRUSTED, trustManaged=0, deviceLocked=1'
private_locked=' User "Private space" (id=11, flags=0x1090) (profile with separate challenge): deviceLocked=1'

TRUST="$owner_open";                                  check "unlocked phone" "$(lock_state)" unlocked
TRUST="$owner_locked";                                check "locked phone" "$(lock_state)" locked
TRUST="$owner_open
$lab_locked";                                         check "in use with a locked Lab compartment" "$(lock_state)" unlocked
TRUST="$owner_open
$private_locked";                                     check "in use with a locked Private Space" "$(lock_state)" unlocked
TRUST=' User "x (current) deviceLocked=0" (id=10, flags=0x410): deviceLocked=1
'"$owner_locked";                                     check "user name cannot fake the state" "$(lock_state)" locked
TRUST="";                                             check "framework not answering" "$(lock_state)" unknown
TRUST=""; POLICY="showing=true";                      check "window policy fallback, locked" "$(lock_state)" locked
TRUST=""; POLICY="showing=false";                     check "window policy fallback, unlocked" "$(lock_state)" unlocked

mkdir -p "$PROC_DIR/100" "$PROC_DIR/200"
printf '/system/bin/sh\0/system_ext/bin/kaeru-bfu\0daemon\0' > "$PROC_DIR/100/cmdline"
printf 'com.android.systemui\0' > "$PROC_DIR/200/cmdline"
alive() { if daemon_alive; then echo yes; else echo no; fi; }
echo 100 > "$PIDFILE"; check "running watchdog is recognised" "$(alive)" yes
echo 200 > "$PIDFILE"; check "PID reused after a reboot is not the watchdog" "$(alive)" no
stop_daemon;           check "stop does not kill the unrelated process" "$KILLED" ""
echo 300 > "$PIDFILE"; check "dead PID" "$(alive)" no
echo 100 > "$PIDFILE"; stop_daemon; check "stop kills the watchdog" "$KILLED" " 100"

restore() { echo "$1" > "$SAVED_USB"; ADB=$2; SETPROPS=""; usb_restore_unlocked; }
restore mtp,adb 1; check "unlock restores USB" "$SETPROPS" " sys.usb.config=mtp,adb"
restore mtp,adb 0; check "unlock does not bring back ADB that was turned off" "$SETPROPS" " sys.usb.config=mtp"
restore adb 0;     check "ADB-only configuration stays off" "$SETPROPS" ""

# Safe config parsing (never executes shell commands; handles leading zeros; rejects junk).
CONF="$STATE_DIR/bfu.conf"
SENTINEL="$WORK/pwned"
rm -f "$SENTINEL"
printf 'BFU_HOURS=08\nUSB_LOCKDOWN=1\ntouch %s\n' "$SENTINEL" > "$CONF"
load_conf
check "load_conf strips leading zero on 08" "$BFU_HOURS" "8"
check "load_conf reads USB_LOCKDOWN=1" "$USB_LOCKDOWN" "1"
check "load_conf does not execute commands" "$([ -e "$SENTINEL" ] && echo yes || echo no)" "no"
printf 'BFU_HOURS=999\nUSB_LOCKDOWN=2\n' > "$CONF"
load_conf
check "load_conf ignores out-of-range BFU_HOURS" "$BFU_HOURS" "0"
check "load_conf ignores invalid USB_LOCKDOWN" "$USB_LOCKDOWN" "0"
BFU_HOURS=12; USB_LOCKDOWN=1; save_conf
BFU_HOURS=0; USB_LOCKDOWN=0; load_conf
check "save_conf round-trips BFU_HOURS" "$BFU_HOURS" "12"
check "save_conf round-trips USB_LOCKDOWN" "$USB_LOCKDOWN" "1"

sed '/^require_root$/,$d' "$MODES_DIR/kaeru-mode.sh" > "$WORK/mode-lib.sh"
. "$WORK/mode-lib.sh"
locked() { if usb_phone_locked; then echo yes; else echo no; fi; }
POLICY=""
TRUST="$owner_open
$lab_locked"; check "USB drivers load with a locked Lab compartment" "$(locked)" no
TRUST="$owner_locked"; check "USB drivers wait while locked" "$(locked)" yes
TRUST="";              check "USB drivers wait when the state is unknown" "$(locked)" yes

[ "$fails" = 0 ] && echo "PASS: lock watchdog" || { echo "FAILED: $fails lock watchdog check(s)"; exit 1; }
