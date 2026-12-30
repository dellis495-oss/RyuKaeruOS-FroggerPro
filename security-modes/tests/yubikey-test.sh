# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: GPL-3.0-only
# Host tests for kaeru-yubikey.sh (raw binary composite KDF matching Linux ryu-yubikey)
# and kaeru-bfu's YubiKey VID 1050 allowlist. Run through run-host-tests.sh.
set -u
fails=0
check() { if [ "$2" = "$3" ]; then echo "ok   $1"; else echo "FAIL $1: expected '$3', got '$2'"; fails=$((fails + 1)); fi; }

T="$WORK/yubikey"
rm -rf "$T"
mkdir -p "$T/state" "$T/usb" "$T/bin" "$T/vaults"
export KAERU_YUBIKEY_TEST=1 KAERU_STATE_DIR="$T/state" KAERU_SYS_USB="$T/usb"
export KAERU_YKCHALRESP="$T/bin/ykchalresp"
export KAERU_CRYPTSETUP="$T/bin/cryptsetup"
export KAERU_RYU_SHARED="$T/bin/ryu-shared"
export KAERU_VAULT_BIN="$T/bin/kaeru-vault"
export KAERU_BFU_BIN="$T/bin/kaeru-bfu"
export KAERU_VAULT_DIR="$T/vaults"
export RYU_SHARED_DEV="$T/fake-p3"
: > "$T/fake-p3"
: > "$T/vaults/work.luks"

CHAL="0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
# Include 0x00 and 0x0a bytes inside the 20-byte HMAC response to prove binary integrity!
RESP="aa00cc0aeeff00112233445566778899aabbccdd"

cat > "$T/bin/ykchalresp" <<EOF
#!/bin/sh
echo "yk:\$*" >> "$T/calls"
echo "$RESP"
EOF
cat > "$T/bin/cryptsetup" <<EOF
#!/bin/sh
echo "cs:\$*" >> "$T/calls"
cat > "$T/cs.key.bin"
EOF
cat > "$T/bin/ryu-shared" <<EOF
#!/bin/sh
echo "shared:\$*" >> "$T/calls"
EOF
cat > "$T/bin/kaeru-vault" <<EOF
#!/bin/sh
echo "vault:\$*" >> "$T/calls"
EOF
cat > "$T/bin/kaeru-bfu" <<EOF
#!/bin/sh
echo "bfu:\$*" >> "$T/calls"
EOF
chmod +x "$T"/bin/*

YK="$MODES_DIR/kaeru-yubikey.sh"
yk() { sh "$YK" "$@"; }

st=$(yk status)
check "no YubiKey present" "$(printf '%s\n' "$st" | sed -n 's/^present=//p')" "0"
check "not enrolled initially" "$(printf '%s\n' "$st" | sed -n 's/^enrolled=//p')" "0"

# Enrollment validation
yk enroll ryu-shared 12345678 1 "$CHAL" hmac-sha1-composite >/dev/null
check "enroll succeeds" "$?" "0"
check "conf mode is 0600" "$(stat -c '%a' "$T/state/yubikey.conf")" "600"
yk enroll ryu-shared 12345678 3 "$CHAL" hmac-sha1-composite >/dev/null 2>&1
check "invalid slot 3 refused" "$([ $? -ne 0 ] && echo refused || echo ok)" "refused"
yk enroll ryu-shared 12345678 1 "bad" hmac-sha1-composite >/dev/null 2>&1
check "invalid challenge refused" "$([ $? -ne 0 ] && echo refused || echo ok)" "refused"

# Refuses unlock when YubiKey absent
printf 'my-base-pass\n' | yk unlock-shared >/dev/null 2>&1
check "unlock-shared fails closed without YubiKey" "$([ $? -ne 0 ] && echo refused || echo ok)" "refused"

# Plug in fake YubiKey VID 1050
mkdir -p "$T/usb/1-1"
echo 1050 > "$T/usb/1-1/idVendor"
: > "$T/calls"
rm -f "$T/cs.key.bin"
printf 'my-base-pass\n' | yk unlock-shared >/dev/null
check "composite unlock-shared succeeds" "$?" "0"
check "cryptsetup called with --key-file=-" "$(grep -c '^cs:.*open --type luks2 --key-file=-' "$T/calls")" "1"
# Exact raw byte match: utf8("my-base-pass") + 0x00 + bytes.fromhex(RESP) (no trailing newline)
want_hex=$(printf 'my-base-pass' | od -An -tx1 | tr -d ' \t\r\n')"00$RESP"
got_hex=$(od -An -tx1 "$T/cs.key.bin" | tr -d ' \t\r\n')
check "raw binary composite secret preserves NUL and LF" "$got_hex" "$want_hex"
check "passphrase never appears in argv/log" "$(grep -c 'my-base-pass' "$T/calls" || true)" "0"

# hmac-sha1-only mode pipes exact 20 raw bytes to cryptsetup
yk enroll vault:work 12345678 2 "$CHAL" hmac-sha1-only >/dev/null
: > "$T/calls"
rm -f "$T/cs.key.bin"
yk unlock-vault work >/dev/null
check "only-mode unlock-vault succeeds" "$?" "0"
got_only_hex=$(od -An -tx1 "$T/cs.key.bin" | tr -d ' \t\r\n')
check "vault received exact 20 raw hmac bytes" "$got_only_hex" "$RESP"

# allow-usb hook calls kaeru-bfu
: > "$T/calls"
yk allow-usb on >/dev/null
check "allow-usb notifies bfu" "$(grep '^bfu:' "$T/calls")" "bfu:yubikey-allow on"

# lock-on-remove does not lock while key is present, locks once unplugged
: > "$T/calls"
yk lock-on-remove on >/dev/null
yk on-remove >/dev/null
check "on-remove keeps unlocked while present" "$(wc -l < "$T/calls" | tr -d ' ')" "0"
rm -f "$T/usb/1-1/idVendor"
yk on-remove >/dev/null
check "on-remove closes vault when removed" "$(grep -c '^vault:close-all$' "$T/calls")" "1"
check "on-remove locks shared when removed" "$(grep -c '^shared:lock --force$' "$T/calls")" "1"

# Refuse dangling symlinked config
ln -sfn "$T/other" "$T/state/yubikey.conf"
yk status >/dev/null 2>&1
check "symlinked yubikey.conf refused" "$([ $? -ne 0 ] && echo refused || echo ok)" "refused"

[ "$fails" = 0 ] && echo "PASS: yubikey" || { echo "FAILED: $fails yubikey check(s)"; exit 1; }
