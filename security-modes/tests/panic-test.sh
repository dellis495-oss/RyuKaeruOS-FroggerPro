# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: GPL-3.0-only
# Host tests for kaeru-panic.sh (fail-closed covert duress/panic handler).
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
echo "\$*" >> "$T/vault.calls"
EOF
cat > "$T/bin/ryu-shared.sh" <<EOF
#!/bin/sh
echo "\$*" >> "$T/shared.calls"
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
check "vault locked" "$(grep -c '^lock$' "$T/vault.calls")" "1"
check "ryu_shared locked" "$(grep -c '^lock$' "$T/shared.calls")" "1"
check "mapper closed" "$(grep -c '^close kaeru_test$' "$T/crypt.calls")" "1"
check "cmd clipboard cleared" "$(grep -c '^clipboard clear$' "$T/cmd.calls")" "1"
check "glyph covert cue sent" "$(grep -c '^cue duress_covert$' "$T/glyph.calls")" "1"

# 4. Fail-closed validation: symlink --root, traversal --root, bad glyph cue
ln -s "$T/root" "$T/root-link"
sh "$PANIC" --status --root "$T/root-link" >/dev/null 2>&1
check "symlink root refused" "$([ $? -ne 0 ] && echo ok || echo bad)" "ok"
sh "$PANIC" --status --root "$T/root/../root" >/dev/null 2>&1
check "traversal root refused" "$([ $? -ne 0 ] && echo ok || echo bad)" "ok"
sh "$PANIC" --status --root "$T/root" --glyph-cue "bad;cue" >/dev/null 2>&1
check "invalid glyph cue refused" "$([ $? -ne 0 ] && echo ok || echo bad)" "ok"

# 5. Symlink cache directory itself is skipped without touching outside target
rm -rf "$T/root/data/local/kaeru/cache"
ln -s "$T/outside" "$T/root/data/local/kaeru/cache"
sh "$PANIC" --covert --root "$T/root" >/dev/null 2>&1
check "symlink cache dir target untouched" "$(cat "$T/outside/keep.txt")" "KEEP_OUTSIDE"

[ "$fails" = 0 ] && echo "PASS: panic" || { echo "FAILED: $fails panic check(s)"; exit 1; }
