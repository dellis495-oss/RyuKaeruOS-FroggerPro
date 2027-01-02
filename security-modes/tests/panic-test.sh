# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: GPL-3.0-only
# Host tests for kaeru-panic.sh (fail-closed covert duress/panic handler + dead-man auto-lock).
# Run through run-host-tests.sh.
set -u
fails=0
check() { if [ "$2" = "$3" ]; then echo "ok   $1"; else echo "FAIL $1: expected '$3', got '$2'"; fails=$((fails + 1)); fi; }

T="$WORK/panic"
rm -rf "$T"
mkdir -p "$T/root/data/local/kaeru/cache" \
         "$T/root/data/local/tmp/kaeru-cache" \
         "$T/root/data/local/ryu-shared/clip" \
         "$T/root/data/local/ryu-shared/handoff" \
         "$T/root/dev/mapper" \
         "$T/bin" \
         "$T/outside"

PANIC="$MODES_DIR/kaeru-panic.sh"

# Seed synthetic secrets and an outside file pointed to by a symlink (must never be touched).
printf 'SECRET_CACHE_VALUE' > "$T/root/data/local/kaeru/cache/sess.tmp"
printf 'SECRET_TMP_VALUE' > "$T/root/data/local/tmp/kaeru-cache/token"
printf 'SECRET_CLIP_VALUE' > "$T/root/data/local/ryu-shared/clip/latest.clip"
printf 'SECRET_HANDOFF_ITEM' > "$T/root/data/local/ryu-shared/handoff/item.bin"
printf 'KEEP_OUTSIDE' > "$T/outside/keep.txt"
ln -s "$T/outside/keep.txt" "$T/root/data/local/ryu-shared/handoff/evil-link"
printf 'mapper' > "$T/root/dev/mapper/kaeru_test"

# Stub external binaries
cat > "$T/bin/kaeru-vault" <<EOF
#!/bin/sh
# Like the real one: "lock" needs a vault name.
[ "\$*" = close-all ] || exit 1
echo "\$*" >> "$T/vault.calls"
[ ! -e "$T/root/data/local/kaeru/cache/sess.tmp" ] || echo early >> "$T/order"
EOF
cat > "$T/bin/ryu-shared.sh" <<EOF
#!/bin/sh
echo "\$*" >> "$T/shared.calls"
[ -e "$T/root/data/local/ryu-shared/handoff/item.bin" ] || echo cleaned >> "$T/order"
EOF
cat > "$T/bin/kaeru-glyph" <<EOF
#!/bin/sh
echo "\$*" >> "$T/glyph.calls"
EOF
cat > "$T/bin/cryptsetup" <<EOF
#!/bin/sh
echo "\$*" >> "$T/crypt.calls"
EOF
cat > "$T/bin/cmd" <<EOF
#!/bin/sh
echo "\$*" >> "$T/cmd.calls"
EOF
chmod +x "$T"/bin/*

export KAERU_VAULT_BIN="$T/bin/kaeru-vault"
export KAERU_RYU_SHARED_BIN="$T/bin/ryu-shared.sh"
export KAERU_GLYPH_BIN="$T/bin/kaeru-glyph"
export KAERU_CRYPTSETUP_BIN="$T/bin/cryptsetup"
export KAERU_CMD_BIN="$T/bin/cmd"

# 1. --status reports readiness and item counts (without symlinks or secret contents)
out=$(sh "$PANIC" --status --root "$T/root")
rc=$?
check "status exits 0" "$rc" "0"
check "status ready" "$(printf '%s\n' "$out" | sed -n 's/^panic_ready=//p')" "1"
check "status ephemeral count" "$(printf '%s\n' "$out" | sed -n 's/^ephemeral_items=//p')" "2"
check "status clip count" "$(printf '%s\n' "$out" | sed -n 's/^clip_items=//p')" "1"
check "status handoff count (excludes symlink)" "$(printf '%s\n' "$out" | sed -n 's/^handoff_items=//p')" "1"
check "status leaks no secrets" "$(printf '%s' "$out" | grep -c 'SECRET_')" "0"

# 2. --dry-run modifies nothing and invokes zero mutating hooks
out=$(sh "$PANIC" --dry-run --root "$T/root")
rc=$?
check "dry-run exits 0" "$rc" "0"
check "dry-run preserves cache file" "$([ -f "$T/root/data/local/kaeru/cache/sess.tmp" ] && echo yes || echo no)" "yes"
check "dry-run preserves clip file" "$([ -f "$T/root/data/local/ryu-shared/clip/latest.clip" ] && echo yes || echo no)" "yes"
check "dry-run preserves handoff file" "$([ -f "$T/root/data/local/ryu-shared/handoff/item.bin" ] && echo yes || echo no)" "yes"
check "dry-run calls no vault lock" "$([ -f "$T/vault.calls" ] && echo yes || echo no)" "no"
check "dry-run calls no glyph cue" "$([ -f "$T/glyph.calls" ] && echo yes || echo no)" "no"
check "dry-run notes glyph plan" "$(printf '%s\n' "$out" | grep -c 'would_trigger_glyph=duress_covert')" "1"

# 3. --covert trigger clears files, locks vaults/mappers, triggers covert glyph, prints nothing, protects outside symlink target
out=$(sh "$PANIC" --covert --root "$T/root")
rc=$?
check "covert trigger exits 0" "$rc" "0"
check "covert produces zero stdout" "$(printf '%s' "$out" | wc -c | tr -d ' ')" "0"
check "cache cleared" "$([ -e "$T/root/data/local/kaeru/cache/sess.tmp" ] && echo no || echo yes)" "yes"
check "tmp cache cleared" "$([ -e "$T/root/data/local/tmp/kaeru-cache/token" ] && echo no || echo yes)" "yes"
check "clip cleared" "$([ -e "$T/root/data/local/ryu-shared/clip/latest.clip" ] && echo no || echo yes)" "yes"
check "handoff cleared" "$([ -e "$T/root/data/local/ryu-shared/handoff/item.bin" ] && echo no || echo yes)" "yes"
check "symlink target outside root untouched" "$(cat "$T/outside/keep.txt")" "KEEP_OUTSIDE"
check "vault locked" "$(grep -c '^close-all$' "$T/vault.calls")" "1"
check "vaults close before the caches are cleared, the shared folder is cleaned before it is locked" "$(tr '\n' ' ' < "$T/order")" "early cleaned "
check "ryu_shared locked" "$(grep -c '^lock --force$' "$T/shared.calls")" "1"
check "mapper closed" "$(grep -c '^close kaeru_test$' "$T/crypt.calls")" "1"
check "cmd clipboard cleared" "$(grep -c '^clipboard clear$' "$T/cmd.calls")" "1"
check "glyph covert cue sent" "$(grep -c '^cue duress_covert$' "$T/glyph.calls")" "1"

# 4. Fail-closed validation: symlink --root, traversal --root, bad glyph cue, bad timeout-sec
ln -s "$T/root" "$T/root-link"
sh "$PANIC" --status --root "$T/root-link" >/dev/null 2>&1
check "symlink root refused" "$([ $? -ne 0 ] && echo ok || echo bad)" "ok"
sh "$PANIC" --status --root "$T/root/../root" >/dev/null 2>&1
check "traversal root refused" "$([ $? -ne 0 ] && echo ok || echo bad)" "ok"
sh "$PANIC" --status --root "$T/root" --glyph-cue "bad;cue" >/dev/null 2>&1
check "invalid glyph cue refused" "$([ $? -ne 0 ] && echo ok || echo bad)" "ok"
sh "$PANIC" --deadman-check --root "$T/root" >/dev/null 2>&1
check "deadman-check without timeout refused" "$([ $? -ne 0 ] && echo ok || echo bad)" "ok"
sh "$PANIC" --deadman-check --timeout-sec 0 --root "$T/root" >/dev/null 2>&1
check "deadman-check zero timeout refused" "$([ $? -ne 0 ] && echo ok || echo bad)" "ok"

# 5. Symlink cache directory itself is skipped without touching outside target
rm -rf "$T/root/data/local/kaeru/cache"
ln -s "$T/outside" "$T/root/data/local/kaeru/cache"
sh "$PANIC" --covert --root "$T/root" >/dev/null 2>&1
check "symlink cache dir target untouched" "$(cat "$T/outside/keep.txt")" "KEEP_OUTSIDE"

# 6. Spaces in --root path handled cleanly (fixes #34 word-splitting note)
SP="$T/root with spaces"
mkdir -p "$SP/data/local/kaeru/cache"
printf 'SPACE_SECRET' > "$SP/data/local/kaeru/cache/s.tmp"
out=$(sh "$PANIC" --status --root "$SP")
check "spaces root status counts item" "$(printf '%s\n' "$out" | sed -n 's/^ephemeral_items=//p')" "1"
sh "$PANIC" --covert --root "$SP" >/dev/null 2>&1
check "spaces root clears item" "$([ -e "$SP/data/local/kaeru/cache/s.tmp" ] && echo no || echo yes)" "yes"

# 7. Dead-man's auto-lock timeout policy: heartbeat, status, fresh OK, dry-run expired, live expired, future tamper, corrupt tamper, symlink tamper
DM="$T/deadman"
mkdir -p "$DM/data/local/kaeru/cache"
printf 'DM_SECRET' > "$DM/data/local/kaeru/cache/c.tmp"

# Unconfigured check is a safe no-op
: > "$T/vault.calls"
KAERU_NOW_EPOCH=1000000 sh "$PANIC" --deadman-check --timeout-sec 300 --root "$DM" >/dev/null 2>&1
check "deadman unconfigured does not trigger" "$(grep -c '^close-all$' "$T/vault.calls")" "0"

# Heartbeat creates state/deadman.ts with mode 0600
KAERU_NOW_EPOCH=1000000 sh "$PANIC" --heartbeat --root "$DM" >/dev/null 2>&1
check "deadman heartbeat created" "$([ -f "$DM/data/local/kaeru/state/deadman.ts" ] && echo yes || echo no)" "yes"
check "deadman heartbeat mode 0600" "$(stat -c '%a' "$DM/data/local/kaeru/state/deadman.ts")" "600"

# Status while fresh
out=$(KAERU_NOW_EPOCH=1000100 sh "$PANIC" --deadman-status --timeout-sec 300 --root "$DM")
check "deadman status configured" "$(printf '%s\n' "$out" | sed -n 's/^deadman_configured=//p')" "1"
check "deadman status age" "$(printf '%s\n' "$out" | sed -n 's/^deadman_age_sec=//p')" "100"
check "deadman status not expired" "$(printf '%s\n' "$out" | sed -n 's/^deadman_expired=//p')" "0"
check "deadman status not tampered" "$(printf '%s\n' "$out" | sed -n 's/^deadman_tampered=//p')" "0"

# Check while fresh does NOT trigger panic
: > "$T/vault.calls"
KAERU_NOW_EPOCH=1000299 sh "$PANIC" --deadman-check --timeout-sec 300 --root "$DM" >/dev/null 2>&1
check "deadman fresh check does not trigger" "$(grep -c '^close-all$' "$T/vault.calls")" "0"

# Dry-run when expired reports plan without deleting
: > "$T/vault.calls"
out=$(KAERU_NOW_EPOCH=1000300 sh "$PANIC" --deadman-check --timeout-sec 300 --dry-run --root "$DM")
check "deadman dry-run expired plans trigger" "$(printf '%s\n' "$out" | grep -c 'would_trigger_deadman=1')" "1"
check "deadman dry-run preserves file" "$([ -f "$DM/data/local/kaeru/cache/c.tmp" ] && echo yes || echo no)" "yes"
check "deadman dry-run calls no vault lock" "$(grep -c '^close-all$' "$T/vault.calls")" "0"

# Live expired check triggers full panic cleanup
: > "$T/vault.calls"
KAERU_NOW_EPOCH=1000300 sh "$PANIC" --deadman-check --timeout-sec 300 --covert --root "$DM" >/dev/null 2>&1
check "deadman expired clears cache" "$([ -e "$DM/data/local/kaeru/cache/c.tmp" ] && echo no || echo yes)" "yes"
check "deadman expired locks vault" "$(grep -c '^close-all$' "$T/vault.calls")" "1"

# Future timestamp tamper triggers fail-closed
printf 'DM_FUTURE' > "$DM/data/local/kaeru/cache/f.tmp"
printf '1005000\n' > "$DM/data/local/kaeru/state/deadman.ts"
out=$(KAERU_NOW_EPOCH=1000000 sh "$PANIC" --deadman-status --timeout-sec 300 --root "$DM")
check "deadman future tamper detected" "$(printf '%s\n' "$out" | sed -n 's/^deadman_tampered=//p')" "1"
KAERU_NOW_EPOCH=1000000 sh "$PANIC" --deadman-check --timeout-sec 300 --covert --root "$DM" >/dev/null 2>&1
check "deadman future tamper triggers cleanup" "$([ -e "$DM/data/local/kaeru/cache/f.tmp" ] && echo no || echo yes)" "yes"

# Corrupt non-numeric timestamp triggers fail-closed
printf 'DM_BAD' > "$DM/data/local/kaeru/cache/b.tmp"
printf 'not-a-timestamp\n' > "$DM/data/local/kaeru/state/deadman.ts"
KAERU_NOW_EPOCH=1000000 sh "$PANIC" --deadman-check --timeout-sec 300 --covert --root "$DM" >/dev/null 2>&1
check "deadman corrupt tamper triggers cleanup" "$([ -e "$DM/data/local/kaeru/cache/b.tmp" ] && echo no || echo yes)" "yes"

# Symlink deadman.ts triggers fail-closed without touching symlink target
rm -f "$DM/data/local/kaeru/state/deadman.ts"
ln -s "$T/outside/keep.txt" "$DM/data/local/kaeru/state/deadman.ts"
printf 'DM_LINK' > "$DM/data/local/kaeru/cache/l.tmp"
KAERU_NOW_EPOCH=1000000 sh "$PANIC" --deadman-check --timeout-sec 300 --covert --root "$DM" >/dev/null 2>&1
check "deadman symlink triggers cleanup" "$([ -e "$DM/data/local/kaeru/cache/l.tmp" ] && echo no || echo yes)" "yes"
check "deadman symlink target untouched" "$(cat "$T/outside/keep.txt")" "KEEP_OUTSIDE"

[ "$fails" = 0 ] && echo "PASS: panic" || { echo "FAILED: $fails panic check(s)"; exit 1; }
