# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: GPL-3.0-only
# `kaeru-mode intrusion start|stop|status`: the security monitor on phones without our init service.
# Run through run-host-tests.sh. The monitor itself is replaced by a stub that only waits.
fails=0
check() { if [ "$2" = "$3" ]; then echo "ok   $1"; else echo "FAIL $1: expected '$3', got '$2'"; fails=$((fails + 1)); fi; }

work="$WORK/monitor"; mkdir -p "$work"
sed '/^require_root$/,$d' "$MODES_DIR/kaeru-mode.sh" > "$work/mode-lib.sh"
. "$work/mode-lib.sh"
STATE_DIR="$work/state"; MONITOR_PID="$STATE_DIR/intrusion.pid"
SERVICE=""; CTL=""
getprop() { case "$1" in init.svc.kaeru_selinux_guard) echo "$SERVICE" ;; esac; }
setprop() { CTL="$CTL $1=$2"; }
log() { :; }
# What `intrusion start` launches: this script again, with "selinux-guard 30".
printf '%s\n' '[ "$1" = selinux-guard ] || exit 9' 'echo "$2" > "$0.interval"' 'while :; do sleep 1; done' > "$work/stub"
MONITOR_SELF="$work/stub"; MONITOR_SHELL=$(command -v sh)

state() { intrusion_monitor status; }
check "not running at first" "$(state)" "intrusion_monitor=stopped"
intrusion_monitor start >/dev/null; check "start succeeds" "$?" 0
first=$(cat "$MONITOR_PID")
trap 'kill "$first" 2>/dev/null' EXIT
check "running after start" "$(state)" "intrusion_monitor=running"
n=0; while [ ! -s "$work/stub.interval" ] && [ $n -lt 50 ]; do sleep 0.05; n=$((n + 1)); done
check "samples every 30 seconds" "$(cat "$work/stub.interval" 2>/dev/null)" 30
intrusion_monitor start >/dev/null
check "a second start keeps the same monitor" "$(cat "$MONITOR_PID")" "$first"
intrusion_monitor stop >/dev/null; check "stop succeeds" "$?" 0
check "stopped after stop" "$(state)" "intrusion_monitor=stopped"
n=0; while kill -0 "$first" 2>/dev/null && [ $n -lt 50 ]; do sleep 0.05; n=$((n + 1)); done
kill -0 "$first" 2>/dev/null; check "the process is gone" "$?" 1
intrusion_monitor stop >/dev/null; check "stop twice is fine" "$?" 0

# A leftover number that now belongs to another program must not count, or be killed.
sleep 60 & other=$!
echo "$other" > "$MONITOR_PID"
check "another program is not the monitor" "$(state)" "intrusion_monitor=stopped"
intrusion_monitor stop >/dev/null
kill -0 "$other" 2>/dev/null; check "another program is left alone" "$?" 0
kill "$other" 2>/dev/null
for junk in "" "-1" "abc" "1 2"; do
    echo "$junk" > "$MONITOR_PID"
    check "junk pid '$junk' is not running" "$(state)" "intrusion_monitor=stopped"
done
rm -f "$MONITOR_PID"

# A monitor that ends at once must be reported, not called started.
MONITOR_SELF="$work/missing"
( intrusion_monitor start ) >/dev/null 2>&1; check "a failed start is reported" "$?" 1

# Our own ROM: init runs the monitor.
SERVICE=stopped
check "ROM state comes from init" "$(state)" "intrusion_monitor=stopped"
intrusion_monitor start >/dev/null
check "ROM start goes through init" "$CTL" " ctl.start=kaeru_selinux_guard"
check "ROM start makes no second monitor" "$([ -e "$MONITOR_PID" ] && echo yes || echo no)" no
SERVICE=running; CTL=""
check "ROM running" "$(state)" "intrusion_monitor=running"
intrusion_monitor stop >/dev/null
check "ROM stop goes through init" "$CTL" " ctl.stop=kaeru_selinux_guard"
( intrusion_monitor bogus ) >/dev/null 2>&1; check "unknown action fails" "$?" 1
grep -q '^    intrusion) *intrusion_monitor "\$@" ;;' "$MODES_DIR/kaeru-mode.sh"; check "the command exists" "$?" 0
[ "$fails" = 0 ] && echo "monitor tests passed" || { echo "$fails monitor tests failed"; exit 1; }
