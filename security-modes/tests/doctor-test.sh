# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: GPL-3.0-only
# Host tests for kaeru-doctor.sh (self-audit + Evil-Maid boot tripwire).
# Run through run-host-tests.sh.
set -u
fails=0
check() { if [ "$2" = "$3" ]; then echo "ok   $1"; else echo "FAIL $1: expected '$3', got '$2'"; fails=$((fails + 1)); fi; }

T="$WORK/doctor"
rm -rf "$T"
mkdir -p "$T/state" "$T/sys" "$T/dev" "$T/bin"
echo hardened > "$T/state/mode"
echo hardened > "$T/state/guard"
printf 'BOOT_A' > "$T/dev/boot_a"
printf 'BOOT_B' > "$T/dev/boot_b"
printf 'VBMETA_A' > "$T/dev/vbmeta_a"
printf 'VBMETA_B' > "$T/dev/vbmeta_b"
{ printf 'LUKS\xba\xbe'; head -c 70000 /dev/zero; } > "$T/dev/ryu_linux"

cat > "$T/bin/getenforce" <<'EOF'
#!/bin/sh
echo "${FAKE_SELINUX:-Enforcing}"
EOF
cat > "$T/bin/getprop" <<'EOF'
#!/bin/sh
case "$1" in
    ro.boot.verifiedbootstate) echo orange ;;
    ro.boot.flash.locked) echo 0 ;;
    ro.boot.vbmeta.digest) echo deadbeef ;;
esac
EOF
cat > "$T/bin/kaeru-ota-guard" <<'EOF'
#!/bin/sh
echo "other_slot_kind=linux"
echo "allow_over_linux=0"
EOF
cat > "$T/bin/ryu-shared.sh" <<'EOF'
#!/bin/sh
echo "state=locked"
EOF
cat > "$T/bin/kaeru-glyph" <<EOF
#!/bin/sh
echo "\$*" >> "$T/glyph.calls"
EOF
cat > "$T/bin/cmd" <<EOF
#!/bin/sh
echo "\$*" >> "$T/cmd.calls"
EOF
chmod +x "$T"/bin/*

export KAERU_STATE_DIR="$T/state"
export KAERU_DOCTOR_DIGESTS="$T/sys/boot-digests.sha256"
export KAERU_BY_NAME="$T/dev"
export KAERU_OTA_GUARD="$T/bin/kaeru-ota-guard"
export KAERU_RYU_SHARED="$T/bin/ryu-shared.sh"
export KAERU_GLYPH_BIN="$T/bin/kaeru-glyph"
export PATH="$T/bin:$PATH"

DOC="$MODES_DIR/kaeru-doctor.sh"

out=$(sh "$DOC" check)
check "no baseline reports no_baseline" "$(printf '%s\n' "$out" | sed -n 's/^tripwire=//p')" "no_baseline"
check "detects luks2 header" "$(printf '%s\n' "$out" | sed -n 's/^slotb_luks=//p')" "luks2"
check "reports ryu_shared locked" "$(printf '%s\n' "$out" | sed -n 's/^ryu_shared=//p')" "locked"

sh "$DOC" baseline >/dev/null
check "baseline created" "$?" "0"
check "baseline mode 0600" "$(stat -c '%a' "$T/sys/boot-digests.sha256")" "600"

out=$(sh "$DOC" check)
check "clean check exits 0" "$?" "0"
check "tripwire ok after baseline" "$(printf '%s\n' "$out" | sed -n 's/^tripwire=//p')" "ok"

jout=$(sh "$DOC" json)
check "json reports tamper false" "$(printf '%s' "$jout" | grep -c '"tamper":false')" "1"

# Simulate Evil-Maid tamper of boot_b
printf 'EVIL_BOOT_B' > "$T/dev/boot_b"
: > "$T/glyph.calls"; : > "$T/cmd.calls"
out=$(sh "$DOC" check 2>"$T/err")
rc=$?
check "tamper exits non-zero" "$([ "$rc" -ne 0 ] && echo fail || echo ok)" "fail"
check "tripwire reports tamper" "$(printf '%s\n' "$out" | sed -n 's/^tripwire=//p')" "tamper"
check "tripwire names boot_b:changed" "$(printf '%s\n' "$out" | sed -n 's/^tripwire_detail=//p')" "boot_b:changed"
check "glyph warned on tamper" "$(grep -c 'cue warn' "$T/glyph.calls")" "1"
check "notification sent on tamper" "$(grep -c 'EVIL-MAID ALERT' "$T/cmd.calls")" "1"

# Restore boot_b, test symlink baseline refusal
printf 'BOOT_B' > "$T/dev/boot_b"
rm -f "$T/sys/boot-digests.sha256"
ln -s "$T/dev/boot_a" "$T/sys/boot-digests.sha256"
out=$(sh "$DOC" check 2>/dev/null)
check "symlink baseline triggers tamper" "$(printf '%s\n' "$out" | sed -n 's/^tripwire=//p')" "tamper"

# Non-enforcing SELinux fails audit
rm -f "$T/sys/boot-digests.sha256"
FAKE_SELINUX=Permissive sh "$DOC" check >/dev/null
check "permissive SELinux exits non-zero" "$([ $? -ne 0 ] && echo fail || echo ok)" "fail"

[ "$fails" = 0 ] && echo "PASS: doctor" || { echo "FAILED: $fails doctor check(s)"; exit 1; }
