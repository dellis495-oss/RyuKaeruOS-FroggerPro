#!/bin/sh
# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: GPL-3.0-only
# Offline host tests for kaeru-usb-backup.sh.
set -eu

MODES_DIR="${MODES_DIR:-$(cd "$(dirname "$0")/.." && pwd)}"
SCRIPT="$MODES_DIR/kaeru-usb-backup.sh"
T="${WORK:-$(mktemp -d)}"
SUB=$(mktemp -d "$T/usb-backup.XXXXXX")
cleanup() { rm -rf "$SUB"; }
trap cleanup EXIT

PASS=0
FAIL=0
ok() { echo "PASS usb-backup: $1"; PASS=$((PASS + 1)); }
bad() { echo "FAIL usb-backup: $1 — $2"; FAIL=$((FAIL + 1)); }

# 1. Syntax & zero openssl/python3 check
if sh -n "$SCRIPT"; then ok "syntax_sh"; else bad "syntax_sh" "sh -n failed"; fi
if grep -v '^[[:space:]]*#' "$SCRIPT" | grep -Eq '\b(openssl|python3|python)\b'; then
    bad "no_openssl_or_python3" "found disallowed dependency"
else
    ok "no_openssl_or_python3"
fi

# 2. Setup fake ryu_shared/backups with encrypted snapshots + .backup.key (key must NOT be exported!)
SRC="$SUB/backups"
USB="$SUB/usb drive"   # intentional space in USB path!
DST="$SUB/restored"
mkdir -p "$SRC/kaeru-pass" "$SRC/kaeru-notes" "$USB"
printf 'FAKE_KEY_HEX' > "$SRC/.backup.key"
chmod 0600 "$SRC/.backup.key"
printf 'opaque-pass-enc-v1' > "$SRC/kaeru-pass/snap-1.bak"
printf '{"v":1,"app":"kaeru-pass","id":"snap-1"}\n' > "$SRC/kaeru-pass/snap-1.manifest.json"
printf 'opaque-notes-enc-v2' > "$SRC/kaeru-notes/snap-n1.bak"
printf '{"v":1,"app":"kaeru-notes","id":"snap-n1"}\n' > "$SRC/kaeru-notes/snap-n1.manifest.json"
chmod 0600 "$SRC/kaeru-pass/"* "$SRC/kaeru-notes/"*

# 3. Export OK, no .backup.key leaked to USB, 0600 modes
if sh "$SCRIPT" --export --src "$SRC" --usb "$USB" --label field-01 >"$SUB/out" 2>&1; then
    grep -q 'EXPORT_OK label=field-01 snapshots=2 files=4' "$SUB/out" && ok "export_ok" || bad "export_ok" "$(cat "$SUB/out")"
else
    bad "export_ok" "$(cat "$SUB/out")"
fi
BUNDLE="$USB/KaeruOS/vault-backups/field-01"
[ ! -e "$BUNDLE/.backup.key" ] && ok "export_no_hmac_key" || bad "export_no_hmac_key" ".backup.key copied to USB!"
[ "$(stat -c '%a' "$BUNDLE/kaeru-pass/snap-1.bak")" = "600" ] && ok "export_mode_0600" || bad "export_mode_0600" "wrong mode"
[ "$(stat -c '%a' "$BUNDLE/bundle-manifest.json")" = "600" ] && ok "export_man_mode_0600" || bad "export_man_mode_0600" "wrong mode"

# 4. List discovers bundle with space in USB root
if LIST_OUT=$(sh "$SCRIPT" --list --usb-root "$USB"); then
    echo "$LIST_OUT" | grep -q "^BACKUP|field-01|2|.*|$BUNDLE$" && ok "list_with_spaces" || bad "list_with_spaces" "$LIST_OUT"
else
    bad "list_with_spaces" "non-zero exit"
fi

# 5. Verify OK
if sh "$SCRIPT" --verify "$BUNDLE" >"$SUB/out" 2>&1; then ok "verify_ok"; else bad "verify_ok" "$(cat "$SUB/out")"; fi

# 6. Restore --dry-run preserves dst
if sh "$SCRIPT" --restore "$BUNDLE" --dst "$DST" --dry-run >"$SUB/out" 2>&1; then
    grep -q 'DRY_RUN=OK files=4' "$SUB/out" && [ ! -e "$DST/kaeru-pass/snap-1.bak" ] && ok "restore_dry_run" || bad "restore_dry_run" "$(cat "$SUB/out")"
else
    bad "restore_dry_run" "$(cat "$SUB/out")"
fi

# 7. Restore full round-trip + exact content + 0600 mode
if sh "$SCRIPT" --restore "$BUNDLE" --dst "$DST" >"$SUB/out" 2>&1; then
    grep -q 'RESTORE_OK files=4' "$SUB/out" \
        && [ "$(cat "$DST/kaeru-pass/snap-1.bak")" = "opaque-pass-enc-v1" ] \
        && [ "$(stat -c '%a' "$DST/kaeru-pass/snap-1.bak")" = "600" ] \
        && ok "restore_ok" || bad "restore_ok" "$(cat "$SUB/out")"
else
    bad "restore_ok" "$(cat "$SUB/out")"
fi

# 8. Refuse overwrite without --force; allow with --force
if sh "$SCRIPT" --restore "$BUNDLE" --dst "$DST" >"$SUB/out" 2>&1; then
    bad "restore_refuse_overwrite" "overwrote without --force"
else
    ok "restore_refuse_overwrite"
fi
if sh "$SCRIPT" --restore "$BUNDLE" --dst "$DST" --force >"$SUB/out" 2>&1; then
    ok "restore_force_overwrite"
else
    bad "restore_force_overwrite" "$(cat "$SUB/out")"
fi

# 9. Tampered snapshot fails verify & blocks restore
cp "$BUNDLE/kaeru-pass/snap-1.bak" "$SUB/snap1.orig"
printf 'TAMPERED!' > "$BUNDLE/kaeru-pass/snap-1.bak"
if sh "$SCRIPT" --verify "$BUNDLE" >"$SUB/out" 2>&1; then
    bad "verify_reject_tamper" "accepted tampered file"
else
    ok "verify_reject_tamper"
fi
if sh "$SCRIPT" --restore "$BUNDLE" --dst "$SUB/dst2" >"$SUB/out" 2>&1; then
    bad "restore_reject_tamper" "restored tampered file"
else
    ok "restore_reject_tamper"
fi
cp "$SUB/snap1.orig" "$BUNDLE/kaeru-pass/snap-1.bak"

# 10. Hardlink refused on export
ln "$SRC/kaeru-pass/snap-1.bak" "$SRC/kaeru-pass/hardlink.bak"
if sh "$SCRIPT" --export --src "$SRC" --usb "$USB" --label hard-test >"$SUB/out" 2>&1; then
    bad "refuse_hardlink" "accepted hardlink"
else
    ok "refuse_hardlink"
fi
rm -f "$SRC/kaeru-pass/hardlink.bak"

# 11. Symlink refused on export & restore
ln -s /etc/passwd "$SRC/kaeru-pass/sym.bak"
if sh "$SCRIPT" --export --src "$SRC" --usb "$USB" --label sym-test >"$SUB/out" 2>&1; then
    bad "refuse_symlink_src" "accepted symlink"
else
    ok "refuse_symlink_src"
fi
rm -f "$SRC/kaeru-pass/sym.bak"

# 12. Traversal in SHA256SUMS refused
cp "$BUNDLE/SHA256SUMS" "$SUB/sums.orig"
printf '%s  ../evil.bak\n' "0000000000000000000000000000000000000000000000000000000000000000" >> "$BUNDLE/SHA256SUMS"
if sh "$SCRIPT" --verify "$BUNDLE" >"$SUB/out" 2>&1; then
    bad "refuse_traversal" "accepted traversal"
else
    ok "refuse_traversal"
fi
cp "$SUB/sums.orig" "$BUNDLE/SHA256SUMS"

# 13. Bad label refused
if sh "$SCRIPT" --export --src "$SRC" --usb "$USB" --label "../escape" >"$SUB/out" 2>&1; then
    bad "refuse_bad_label" "accepted bad label"
else
    ok "refuse_bad_label"
fi

# 14. A drive that stores something else than it was given: no bundle may claim to be good.
mkdir -p "$SUB/bin"
REAL_CAT=$(command -v cat)
printf '#!/bin/sh\n"%s" "$@"; case "$1" in *.bak) printf X ;; esac\n' "$REAL_CAT" > "$SUB/bin/cat"
chmod +x "$SUB/bin/cat"
if PATH="$SUB/bin:$PATH" sh "$SCRIPT" --export --src "$SRC" --usb "$USB" --label badcopy >"$SUB/out" 2>&1; then
    bad "export_detects_bad_copy" "exported a damaged copy"
else
    ok "export_detects_bad_copy"
fi
[ ! -e "$USB/KaeruOS/vault-backups/badcopy" ] && ok "failed_export_removed" || bad "failed_export_removed" "unfinished bundle left"

# 15. The same while restoring over existing files: the good file must survive.
if PATH="$SUB/bin:$PATH" sh "$SCRIPT" --restore "$BUNDLE" --dst "$DST" --force >"$SUB/out" 2>&1; then
    bad "restore_detects_bad_copy" "restored a damaged copy"
elif [ "$(cat "$DST/kaeru-pass/snap-1.bak")" = "opaque-pass-enc-v1" ] && [ "$(cat "$DST/kaeru-notes/snap-n1.bak")" = "opaque-notes-enc-v2" ]; then
    ok "restore_keeps_good_file"
else
    bad "restore_keeps_good_file" "existing snapshot was replaced by a damaged one"
fi

# 16. SHA256SUMS changes between the check and the restore: the path is checked again.
printf '#!/bin/sh\n[ "$2" != "%s" ] || printf "%%064d  ../../evil.bak\\n" 0 > "%s/SHA256SUMS"\nexec %s "$@"\n' \
    "$SUB/dst3" "$BUNDLE" "$(command -v chmod)" > "$SUB/bin/chmod"
chmod +x "$SUB/bin/chmod"
cp "$BUNDLE/SHA256SUMS" "$SUB/sums.orig"
if PATH="$SUB/bin:$PATH" sh "$SCRIPT" --restore "$BUNDLE" --dst "$SUB/dst3" >"$SUB/out" 2>&1; then
    bad "refuse_changed_sums" "accepted"
else
    grep -q 'unsafe path' "$SUB/out" && ok "refuse_changed_sums" || bad "refuse_changed_sums" "$(cat "$SUB/out")"
fi
cp "$SUB/sums.orig" "$BUNDLE/SHA256SUMS"

echo "usb-backup tests: $PASS passed, $FAIL failed"
[ "$FAIL" -eq 0 ]
