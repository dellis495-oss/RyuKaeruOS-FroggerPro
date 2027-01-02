#!/usr/bin/env sh
# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: GPL-3.0-only
# Host tests for kaeru-shell-lib.sh (POSIX sh/mksh).
set -eu

MODES_DIR="${MODES_DIR:-$(cd -- "$(dirname -- "$0")/.." && pwd)}"
WORK="${WORK:-$(mktemp -d)}"
LIB="$MODES_DIR/kaeru-shell-lib.sh"

# shellcheck disable=SC1090
. "$LIB"

TDIR="$WORK/shell-lib-test"
rm -rf -- "$TDIR"
mkdir -p -- "$TDIR/real/sub" "$TDIR/dir with spaces"
PASS=0
FAIL=0

ok() { PASS=$((PASS + 1)); }
bad() { printf 'FAIL: %s\n' "$1" >&2; FAIL=$((FAIL + 1)); }

# 1. kaeru_validate_safe_label
for good in "backup-2026" "a.b_c" "kit1"; do
    kaeru_validate_safe_label "$good" && ok || bad "label should pass: $good"
done
for badlbl in "" ".hidden" "a..b" "a/b" "a b" "a;b" "xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx"; do
    kaeru_validate_safe_label "$badlbl" && bad "label should fail: $badlbl" || ok
done

# 2. kaeru_validate_safe_relpath
for good in "linux/boot.img" "kaeru-pass/a.bak" "file.txt"; do
    kaeru_validate_safe_relpath "$good" && ok || bad "relpath should pass: $good"
done
for badrel in "" "/etc/passwd" "../escape" "a/../b" "a/.." "./a" "a//b" 'a\b'; do
    kaeru_validate_safe_relpath "$badrel" && bad "relpath should fail: $badrel" || ok
done

# 3. kaeru_sha256_file + kaeru_validate_sha256
printf 'hello kaeru\n' > "$TDIR/real/hello.txt"
ln -s "$TDIR/real/hello.txt" "$TDIR/real/hello.link"
digest=$(kaeru_sha256_file "$TDIR/real/hello.txt")
kaeru_validate_sha256 "$digest" && ok || bad "valid sha256 rejected: $digest"
expected=$(sha256sum "$TDIR/real/hello.txt" | awk '{print $1}')
[ "$digest" = "$expected" ] && ok || bad "digest mismatch: $digest vs $expected"
kaeru_sha256_file "$TDIR/real/hello.link" >/dev/null 2>&1 && bad "symlink hash should fail" || ok
kaeru_validate_sha256 "ABCD" && bad "short/upper sha256 should fail" || ok

# 4. kaeru_refuse_symlink_tree
kaeru_refuse_symlink_tree "$TDIR/real/sub" "$TDIR" && ok || bad "safe tree rejected"
ln -s "$TDIR/real" "$TDIR/symdir"
kaeru_refuse_symlink_tree "$TDIR/symdir/sub" "$TDIR" && bad "symlink ancestor accepted" || ok
kaeru_refuse_symlink_tree "$TDIR/real/hello.link" "$TDIR" && bad "symlink leaf accepted" || ok

# 5. kaeru_atomic_copy_0600 (incl. spaces in path and symlink refusal)
dst="$TDIR/dir with spaces/copied.txt"
kaeru_atomic_copy_0600 "$TDIR/real/hello.txt" "$dst" && ok || bad "atomic copy failed"
[ "$(cat "$dst")" = "hello kaeru" ] && ok || bad "copied content mismatch"
mode=$(stat -c '%a' "$dst")
[ "$mode" = "600" ] && ok || bad "expected mode 600, got $mode"
kaeru_atomic_copy_0600 "$TDIR/real/hello.link" "$TDIR/bad1.txt" && bad "copy from symlink accepted" || ok
kaeru_atomic_copy_0600 "$TDIR/real/hello.txt" "$TDIR/real/hello.link" && bad "copy to symlink accepted" || ok
kaeru_atomic_copy_0600 "$TDIR/real/hello.txt" "$TDIR/symdir/bad2.txt" && bad "copy into symlink dir accepted" || ok

printf 'shell-lib tests: %s passed, %s failed\n' "$PASS" "$FAIL"
[ "$FAIL" -eq 0 ]
