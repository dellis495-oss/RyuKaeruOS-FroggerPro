#!/usr/bin/env bash
# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: GPL-3.0-only
# Host tests for kaeru-mode's firewall guards, the kaeru-bfu lock watchdog and kaeru-burn. No phone needed.
#
# Firewall tests load real rules inside a throwaway network namespace, so nothing on this
# computer changes. They need iptables, ip6tables, ip, ping and user namespaces; without them they are
# reported as SKIPPED, not passed.
set -euo pipefail

here=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
MODES_DIR=${MODES_DIR:-$(dirname -- "$here")}
export MODES_DIR
work=$(mktemp -d)
trap 'rm -rf -- "$work"' EXIT
export WORK=$work
# The phone's /system/bin/sh is mksh.
shell=$(command -v mksh || command -v bash)
echo "shell: $shell"
status=0

"$shell" "$here/shell-lib-test.sh" || status=1
"$shell" "$here/bfu-test.sh" || status=1
"$shell" "$here/monitor-test.sh" || status=1
"$shell" "$here/yubikey-test.sh" || status=1
"$shell" "$here/doctor-test.sh" || status=1
"$shell" "$here/usb-gadget-test.sh" || status=1
"$shell" "$here/panic-test.sh" || status=1
"$shell" "$here/usb-linux-test.sh" || status=1
"$shell" "$here/usb-backup-test.sh" || status=1
bash "$here/vpn-route-test.sh" || status=1
# Burn runs against stubs in a throwaway directory only, never as root.
if [ "$(id -u)" != 0 ]; then
    BURN_SHELL=$shell bash "$here/burn-test.sh" || status=1
    BURN_SHELL=$shell bash "$MODES_DIR/../recovery/ryu/tests/linux-wipe-test.sh" || status=1
else
    echo "SKIPPED: burn tests (never run as root)"
fi

if command -v iptables >/dev/null && command -v ip6tables >/dev/null && command -v ip >/dev/null &&
    command -v ping >/dev/null &&
    unshare -rn iptables -w -S >/dev/null 2>&1 && unshare -rn ip6tables -w -S >/dev/null 2>&1; then
    unshare -rn "$shell" "$here/firewall-test.sh" || status=1
else
    echo "SKIPPED: firewall tests (need iptables, ip6tables, ip, ping and user namespaces)"
fi
exit "$status"
