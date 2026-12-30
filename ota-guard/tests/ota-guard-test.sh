#!/usr/bin/env bash
# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: GPL-3.0-only
# Host tests for kaeru-ota-guard.sh with fake Android commands. No phone needed.
#   ota-guard/tests/ota-guard-test.sh     (SH="busybox sh" picks another shell)
set -euo pipefail
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
mkdir -p "$T/bin" "$T/dev" "$T/pm"
export T KAERU_STATE_DIR=$T/state KAERU_BY_NAME=$T/dev KAERU_OTA_GUARD_TEST=1 PATH="$T/bin:$PATH"
echo '#!/bin/sh
cat "$T/slot"' > "$T/bin/getprop"
echo '#!/bin/sh
echo "$*" >> "$T/notes"' > "$T/bin/cmd"
cat > "$T/bin/pm" <<'PM'
#!/bin/sh
case "$1 $2" in
    "list users") printf 'Users:\n\tUserInfo{0:Owner:c13} running\n'; [ -e "$T/user10" ] && printf '\tUserInfo{10:Lab:410} running\n'; exit 0 ;;
    "list packages") [ -e "$T/pm/off-$5" ] || echo "package:$6" ;;
    "disable-user --user") : > "$T/pm/off-$3" ;;
    "enable --user") [ -e "$T/pm-broken" ] && exit 1; rm -f "$T/pm/off-$3" ;;
esac
PM
chmod +x "$T"/bin/*
guard() { ${SH:-sh} "$HERE/../kaeru-ota-guard.sh" "$@"; }
image() { { printf 'ANDROID!'; head -c 36 /dev/zero; printf '%s' "$1"; head -c 8192 /dev/zero; } > "$2"; }
linux() { image "quiet splash pmos_boot_uuid=1 pmos_root_uuid=2" "$T/dev/boot_b"; }
reset() { rm -rf "$KAERU_STATE_DIR" "$T"/pm/* "$T"/dev/* "$T/notes" "$T/user10" "$T/pm-broken"; echo _a > "$T/slot"; image "" "$T/dev/boot_a"; }
n=0
ok() { n=$((n + 1)); if eval "$2"; then echo "ok $n $1"; else echo "FAIL $n $1"; exit 1; fi; }
off() { [ -e "$T/pm/off-$1" ]; }
notes() { if [ -e "$T/notes" ]; then wc -l < "$T/notes"; else echo 0; fi; }

reset; linux; guard check >/dev/null
ok "Linux turns the Updater off" 'off 0 && [ "$(notes)" -eq 1 ]'
guard check >/dev/null
ok "second boot stays off without another notification" 'off 0 && [ "$(notes)" -eq 1 ]'
image "" "$T/dev/boot_b"; guard check >/dev/null
ok "Android in the slot turns it back on" '! off 0 && [ ! -e "$KAERU_STATE_DIR/ota-guard-disabled" ]'

reset; image "" "$T/dev/boot_b"; guard check
ok "Android changes nothing" '! off 0 && [ "$(notes)" -eq 0 ]'

reset; image "" "$T/dev/boot_b"; : > "$T/pm/off-0"; guard check
ok "an Updater the user turned off stays off" 'off 0'
linux; guard check; image "" "$T/dev/boot_b"; guard check
ok "also after Linux came and went" 'off 0'

reset; linux; guard check >/dev/null; rm "$T/dev/boot_b"; guard check >/dev/null
ok "unreadable slot keeps the current state (off)" 'off 0'
reset; guard check >/dev/null
ok "unreadable slot keeps the current state (on)" '! off 0'
reset; head -c 8192 /dev/zero > "$T/dev/boot_b"; guard check
ok "an empty slot does not block updates" '! off 0'
linux; guard check >/dev/null; head -c 8192 /dev/zero > "$T/dev/boot_b"; guard check >/dev/null
ok "wiping Linux turns it back on" '! off 0'

reset; linux; echo _b > "$T/slot"; guard check
ok "only the other slot counts" '! off 0'
reset; linux; : > "$T/slot"; guard check >/dev/null
ok "unknown running slot changes nothing" '! off 0'

reset; linux; : > "$T/user10"; guard check >/dev/null
ok "every Android user is covered" 'off 0 && off 10'
guard allow >/dev/null
ok "allow turns it back on for all" '! off 0 && ! off 10'
guard check >/dev/null
ok "allow survives a reboot" '! off 0'
guard protect >/dev/null
ok "protect turns it off again" 'off 0 && off 10'
: > "$T/pm-broken"; guard allow >/dev/null || true; rm "$T/pm-broken"; guard check >/dev/null
ok "a failed re-enable is retried" '! off 0 && ! off 10'

reset; linux; status=$(guard status)
ok "status reports Linux" 'grep -qx other_slot_kind=linux <<< "$status"'
reset; linux; guard check >/dev/null
printf '0' > "$KAERU_STATE_DIR/ota-guard-disabled"
image "" "$T/dev/boot_b"; guard check >/dev/null
ok "re-enable handles state file without trailing newline" '! off 0 && [ ! -e "$KAERU_STATE_DIR/ota-guard-disabled" ]'
# REAL_LINUX_BOOT=<boot.img> also checks a real slot B boot image.
if [ -n "${REAL_LINUX_BOOT:-}" ]; then
    reset; cp "$REAL_LINUX_BOOT" "$T/dev/boot_b"; status=$(guard status)
    ok "real Linux boot image is recognised" 'grep -qx other_slot_kind=linux <<< "$status"'
fi
echo "$n tests passed"
