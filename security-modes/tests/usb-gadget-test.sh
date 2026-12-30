# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: GPL-3.0-only
# Host tests for kaeru-usb-gadget.sh (ConfigFS switcher + RO ISO / symlink / posture guards).
# Run through run-host-tests.sh.
set -u
fails=0
check() { if [ "$2" = "$3" ]; then echo "ok   $1"; else echo "FAIL $1: expected '$3', got '$2'"; fails=$((fails + 1)); fi; }

T="$WORK/gadget"
rm -rf "$T"
mkdir -p "$T/g1/configs/b.1" "$T/g1/functions/ncm.gs6" "$T/g1/functions/hid.0" \
    "$T/g1/functions/mass_storage.0/lun.0" "$T/state" "$T/shared" "$T/private" "$T/bin"
echo "" > "$T/g1/UDC"
echo 0 > "$T/g1/functions/mass_storage.0/lun.0/ro"
echo "" > "$T/g1/functions/mass_storage.0/lun.0/file"
echo ops > "$T/state/mode"
echo iso > "$T/shared/live.iso"
echo secret > "$T/private/vault.iso"
ln -s "$T/shared/live.iso" "$T/shared/link.iso"
echo txt > "$T/shared/notes.txt"

cat > "$T/bin/getprop" <<EOF
#!/bin/sh
case "\$1" in
    sys.usb.controller) echo a600000.dwc3 ;;
    sys.usb.config) cat "$T/usb.cfg" 2>/dev/null || echo none ;;
esac
EOF
cat > "$T/bin/setprop" <<EOF
#!/bin/sh
[ "\$1" = sys.usb.config ] && echo "\$2" > "$T/usb.cfg"
EOF
cat > "$T/bin/cmd" <<EOF
#!/bin/sh
echo "\$*" >> "$T/cmd.calls"
EOF
chmod +x "$T"/bin/*

export KAERU_USB_GADGET_TEST=1
export KAERU_GADGET_DIR="$T/g1"
export KAERU_STATE_DIR="$T/state"
export KAERU_USB_ALLOWED_ROOT="$T/shared"
export PATH="$T/bin:$PATH"

UG="$MODES_DIR/kaeru-usb-gadget.sh"

st=$(sh "$UG" status)
check "status reports gadget ok" "$(printf '%s\n' "$st" | sed -n 's/^gadget=//p')" "ok"

sh "$UG" set ncm >/dev/null
check "ncm binds UDC" "$(cat "$T/g1/UDC")" "a600000.dwc3"
check "ncm links function" "$(readlink "$T/g1/configs/b.1/f1")" "$T/g1/functions/ncm.gs6"

sh "$UG" set hid >/dev/null
check "hid links function" "$(readlink "$T/g1/configs/b.1/f1")" "$T/g1/functions/hid.0"

sh "$UG" set mass-storage-ro "$T/shared/live.iso" >/dev/null
check "mass-storage-ro succeeds" "$?" "0"
check "mass-storage-ro sets ro=1" "$(cat "$T/g1/functions/mass_storage.0/lun.0/ro")" "1"
check "mass-storage-ro attaches iso" "$(cat "$T/g1/functions/mass_storage.0/lun.0/file")" "$T/shared/live.iso"

sh "$UG" set mass-storage-ro "$T/shared/link.iso" >/dev/null 2>&1
check "refuses symlink iso" "$([ $? -ne 0 ] && echo refused || echo ok)" "refused"

sh "$UG" set mass-storage-ro "$T/private/vault.iso" >/dev/null 2>&1
check "refuses iso outside shared storage" "$([ $? -ne 0 ] && echo refused || echo ok)" "refused"

sh "$UG" set mass-storage-ro "$T/shared/notes.txt" >/dev/null 2>&1
check "refuses non-iso extension" "$([ $? -ne 0 ] && echo refused || echo ok)" "refused"

sh "$UG" set lockdown >/dev/null
check "lockdown sets usb config none" "$(cat "$T/usb.cfg")" "none"
check "lockdown disables usb data" "$(grep -c 'usb enable-usb-data false' "$T/cmd.calls")" "1"

echo hardened > "$T/state/mode"
sh "$UG" set adb >/dev/null 2>&1
check "refuses adb in hardened mode" "$([ $? -ne 0 ] && echo refused || echo ok)" "refused"

echo dark > "$T/state/mode"
sh "$UG" set adb >/dev/null 2>&1
check "refuses adb in dark mode" "$([ $? -ne 0 ] && echo refused || echo ok)" "refused"

echo ops > "$T/state/mode"
sh "$UG" set adb >/dev/null
check "allows adb in ops mode" "$(cat "$T/usb.cfg")" "mtp,adb"

[ "$fails" = 0 ] && echo "PASS: usb-gadget" || { echo "FAILED: $fails usb-gadget check(s)"; exit 1; }
