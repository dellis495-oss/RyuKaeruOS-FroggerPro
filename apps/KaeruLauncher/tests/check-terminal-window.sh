#!/usr/bin/env bash
# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: GPL-3.0-only
# Run with the candidate build booted and the unlocked phone at KaeruLauncher home in portrait.
set -euo pipefail

launcher='org.froggerpro.launcher/com.android.launcher3.uioverrides.QuickstepLauncher'

fail() { printf 'FAIL %s\n' "$*" >&2; exit 1; }
skip() { printf 'SKIP %s\n' "$*" >&2; exit 77; }

[[ $(adb get-state 2>/dev/null) == device ]] || skip "Connect one authorized ADB device or set ANDROID_SERIAL."
[[ $(adb shell getprop ro.product.device | tr -d '\r') == FroggerPro ]] || skip "The connected phone is not FroggerPro."
[[ $(adb shell getprop ro.kaeru.release_hardened | tr -d '\r') == 1 ]] || skip "Boot a hardened FroggerPro build."
if [[ $# -gt 0 ]]; then
    [[ $(adb shell getprop ro.build.version.incremental | tr -d '\r') == "$1" ]] ||
        skip "The phone is running a different build. Expected $1."
fi

read_window_state() {
    adb shell dumpsys window | tr -d '\r' | awk -v launcher="$launcher" '
        /mCurrentFocus=Window\{/ && index($0, launcher) {
            focus = $0
            sub(/^.*mCurrentFocus=Window\{/, "", focus)
            sub(/[[:space:]].*$/, "", focus)
        }
        /^[[:space:]]+Window #[0-9]+ Window\{/ {
            window = index($0, launcher) ? substr($3, 8) : ""
        }
        window != "" && /^[[:space:]]+fl=/ {
            found[window] = 1
            sub(/^[[:space:]]+fl=/, "")
            if ($0 ~ /(^|[[:space:]])SECURE([[:space:]]|$)/) secure[window] = 1
        }
        window != "" && /^[[:space:]]+pfl=/ {
            sub(/^[[:space:]]+pfl=/, "")
            if ($0 ~ /(^|[[:space:]])HIDE_NON_SYSTEM_OVERLAY_WINDOWS([[:space:]]|$)/) hidden[window] = 1
        }
        END {
            if (!found[focus]) print "unknown"
            else if (secure[focus] && hidden[focus]) print "protected"
            else if (secure[focus] || hidden[focus]) print "partial"
            else print "normal"
        }
    '
}

expect_window_state() {
    local expected=$1 state attempt
    for ((attempt = 0; attempt < 10; attempt++)); do
        state=$(read_window_state)
        [[ $state != "$expected" ]] || return 0
        sleep 0.3
    done
    fail "Expected launcher window state $expected, observed $state."
}

[[ $(read_window_state) == normal ]] || skip "Open KaeruLauncher home before running this check."
size=$(adb shell dumpsys window displays | tr -d '\r' |
    awk '/^[[:space:]]+init=/ && match($0, / cur=[0-9]+x[0-9]+/) && !seen++ { print substr($0, RSTART + 5, RLENGTH - 5) }')
[[ $size =~ ^([0-9]+)x([0-9]+)$ ]] || fail "Could not read display size."
width=${BASH_REMATCH[1]}
height=${BASH_REMATCH[2]}
(( width < height )) || skip "Run the check with the phone in portrait."

# Exercise the same upward workspace gesture used to open the home terminal.
x=$((width / 2))
trap 'adb shell input keyevent KEYCODE_HOME >/dev/null 2>&1 || true' EXIT
adb shell input swipe "$x" "$((height * 3 / 4))" "$x" "$((height / 3))" 300
expect_window_state protected

adb shell input keyevent KEYCODE_HOME
expect_window_state normal
trap - EXIT
printf 'PASS terminal capture and overlay protection, including restoration on Home\n'
