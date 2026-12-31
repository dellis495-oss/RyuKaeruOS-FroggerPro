#!/bin/sh
# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: GPL-3.0-only
# Offline host tests for ryu_sparse_write.cpp and kaeru-usb-linux.sh.
set -eu

MODES_DIR="${MODES_DIR:-$(cd "$(dirname "$0")/.." && pwd)}"
SCRIPT="$MODES_DIR/kaeru-usb-linux.sh"
CPP="$MODES_DIR/ryu_sparse_write.cpp"
T="${WORK:-$(mktemp -d)}"
SUB=$(mktemp -d "$T/usb-linux.XXXXXX")
cleanup() { rm -rf "$SUB"; }
trap cleanup EXIT

PASS=0
FAIL=0
ok() { echo "PASS usb-linux: $1"; PASS=$((PASS + 1)); }
bad() { echo "FAIL usb-linux: $1 — $2"; FAIL=$((FAIL + 1)); }

# 1. Compile ryu_sparse_write.cpp strictly with -std=c++20 -Wall -Wextra -Werror
BIN="$SUB/ryu-sparse-write"
if command -v g++ >/dev/null 2>&1; then
    if g++ -std=c++20 -Wall -Wextra -Werror -O2 -o "$BIN" "$CPP" 2>"$SUB/build.err"; then
        ok "compile_cpp_strict"
    else
        bad "compile_cpp_strict" "$(cat "$SUB/build.err")"
        exit 1
    fi
else
    echo "SKIP usb-linux: g++ not installed"
    exit 0
fi

# 2. Syntax check kaeru-usb-linux.sh (no openssl / python3 invocations in script body)
if sh -n "$SCRIPT"; then ok "syntax_sh"; else bad "syntax_sh" "sh -n failed"; fi
if grep -v '^[[:space:]]*#' "$SCRIPT" | grep -Eq '\b(openssl|python3|python)\b'; then
    bad "no_openssl_or_python3" "found disallowed dependency"
else
    ok "no_openssl_or_python3"
fi

# 3. Build a real multi-part sparse ryu-field-kit-v1 (RAW + FILL + DONT_CARE + CRC32) using python3 in TEST ONLY
KIT="$SUB/usb/KaeruOS/field-kit-nethunter"
RAW_IMG="$SUB/expected_raw.bin"
mkdir -p "$KIT/linux" "$SUB/fake_root/dev/block/by-name" "$SUB/fake_root/parts"
python3 - "$KIT/linux" "$RAW_IMG" <<'PY'
import hashlib, struct, sys
from pathlib import Path
ldir = Path(sys.argv[1])
raw_out = Path(sys.argv[2])
blk = 4096
# 4 blocks: RAW(1), FILL(1), DONT_CARE(1), RAW(1)
b0 = bytes((i * 37 + 11) & 0xFF for i in range(blk))
b1 = bytes.fromhex("deadbeef") * (blk // 4)
b2 = b"\x00" * blk
b3 = bytes((i * 13 + 99) & 0xFF for i in range(blk))
raw_out.write_bytes(b0 + b1 + b2 + b3)

hdr = struct.pack("<IHHHHIIII", 0xED26FF3A, 1, 0, 28, 12, blk, 4, 5, 0)
c0 = struct.pack("<HHII", 0xCAC1, 0, 1, 12 + blk) + b0
c1 = struct.pack("<HHII", 0xCAC2, 0, 1, 16) + bytes.fromhex("deadbeef")
c2 = struct.pack("<HHII", 0xCAC3, 0, 1, 12)
c3 = struct.pack("<HHII", 0xCAC1, 0, 1, 12 + blk) + b3
c4 = struct.pack("<HHII", 0xCAC4, 0, 0, 16) + struct.pack("<I", 0)
stream = hdr + c0 + c1 + c2 + c3 + c4
mid = len(stream) // 2
(ldir / "ryu_linux.simg.part00").write_bytes(stream[:mid])
(ldir / "ryu_linux.simg.part01").write_bytes(stream[mid:])
(ldir / "boot.img").write_bytes(b"ANDROID!LINUX root=UUID=1234".ljust(4096, b"\0"))
(ldir / "init_boot.img").write_bytes(b"IMG-init_boot-" * 64)
(ldir / "vbmeta.img").write_bytes(b"AVB0".ljust(112, b"\0") + struct.pack(">Q", 0x6a000005).ljust(144, b"\0"))
(ldir / "PUBLIC.txt").write_text("Distro: nethunter\nPassword: configured\n")
PY

# Write SHA256SUMS (vbmeta strictly last) + manifest.json
(
    cd "$KIT"
    sha256sum linux/boot.img linux/init_boot.img linux/vbmeta.img linux/ryu_linux.simg.part00 linux/ryu_linux.simg.part01 > SHA256SUMS
)
cat > "$KIT/manifest.json" <<'JSON'
{
  "created_utc": "2026-12-30T21:00:00Z",
  "format": "ryu-field-kit-v1",
  "kit_id": "20261230-nethunter",
  "linux": {
    "distro": "nethunter",
    "layout": "ryu_linux",
    "rootfs_expanded_bytes": 16384,
    "rootfs_sparse": true
  }
}
JSON

# Fake block files & by-name links (Slot A active = untouched, Slot B target)
dd if=/dev/zero of="$SUB/fake_root/parts/ryu_linux" bs=4096 count=4 2>/dev/null
ln -s "$SUB/fake_root/parts/ryu_linux" "$SUB/fake_root/dev/block/by-name/ryu_linux"
for p in boot init_boot vbmeta; do
    printf 'ACTIVE_SLOT_A_%s' "$p" > "$SUB/fake_root/parts/${p}_a"
    dd if=/dev/zero of="$SUB/fake_root/parts/${p}_b" bs=4096 count=1 2>/dev/null
    ln -s "$SUB/fake_root/parts/${p}_a" "$SUB/fake_root/dev/block/by-name/${p}_a"
    ln -s "$SUB/fake_root/parts/${p}_b" "$SUB/fake_root/dev/block/by-name/${p}_b"
done
cp "$KIT/linux/vbmeta.img" "$SUB/fake_root/parts/vbmeta_a"   # same rollback index
ACTIVE_A_BEFORE=$(sha256sum "$SUB/fake_root/parts/boot_a" | awk '{print $1}')
: > "$SUB/empty_mounts"
export KAERU_STAGE_ROOT="$SUB/stage"

# 4. --list
if LIST_OUT=$(KAERU_SPARSE_WRITER="$BIN" KAERU_PROC_MOUNTS="$SUB/empty_mounts" sh "$SCRIPT" --list --usb-root "$SUB/usb"); then
    echo "$LIST_OUT" | grep -q '^KIT|20261230-nethunter|nethunter|ryu_linux|' && ok "list_kit" || bad "list_kit" "$LIST_OUT"
else
    bad "list_kit" "non-zero exit"
fi

# 5. --verify OK
if KAERU_SPARSE_WRITER="$BIN" KAERU_PROC_MOUNTS="$SUB/empty_mounts" sh "$SCRIPT" --verify "$KIT" >"$SUB/out" 2>&1; then
    ok "verify_ok"
else
    bad "verify_ok" "$(cat "$SUB/out")"
fi

# 6. --dry-run OK (does not modify target)
if KAERU_SPARSE_WRITER="$BIN" KAERU_PROC_MOUNTS="$SUB/empty_mounts" sh "$SCRIPT" --install "$KIT" --dry-run --root "$SUB/fake_root" --slot-suffix _a >"$SUB/out" 2>&1; then
    grep -q 'DRY_RUN=OK active=_a target=_b' "$SUB/out" && ok "dry_run_ok" || bad "dry_run_ok" "$(cat "$SUB/out")"
else
    bad "dry_run_ok" "$(cat "$SUB/out")"
fi

# 7. Mounted ryu_linux refused
echo "/dev/mapper/ryu-shared /data/local/ryu-shared ext4 rw 0 0" > "$SUB/busy_mounts"
if KAERU_SPARSE_WRITER="$BIN" KAERU_PROC_MOUNTS="$SUB/busy_mounts" sh "$SCRIPT" --install "$KIT" --dry-run --root "$SUB/fake_root" --slot-suffix _a >"$SUB/out" 2>&1; then
    bad "refuse_mounted" "accepted while mounted"
else
    ok "refuse_mounted"
fi

# 8. Full fake-device --install + exact expanded sparse & boot image read-back + Slot A untouched
if KAERU_SPARSE_WRITER="$BIN" KAERU_PROC_MOUNTS="$SUB/empty_mounts" sh "$SCRIPT" --install "$KIT" --root "$SUB/fake_root" --slot-suffix _a >"$SUB/out" 2>&1; then
    grep -q 'INSTALL_OK active=_a target=_b' "$SUB/out" || bad "install_status" "$(cat "$SUB/out")"
    WANT_RAW=$(sha256sum "$RAW_IMG" | awk '{print $1}')
    GOT_RAW=$(sha256sum "$SUB/fake_root/parts/ryu_linux" | awk '{print $1}')
    [ "$WANT_RAW" = "$GOT_RAW" ] && ok "install_sparse_exact_match" || bad "install_sparse_exact_match" "want=$WANT_RAW got=$GOT_RAW"
    ACTIVE_A_AFTER=$(sha256sum "$SUB/fake_root/parts/boot_a" | awk '{print $1}')
    [ "$ACTIVE_A_BEFORE" = "$ACTIVE_A_AFTER" ] && ok "active_slot_a_untouched" || bad "active_slot_a_untouched" "Slot A modified!"
    WANT_BOOT=$(sha256sum "$KIT/linux/boot.img" | awk '{print $1}')
    GOT_BOOT=$(head -c "$(stat -c %s "$KIT/linux/boot.img")" "$SUB/fake_root/parts/boot_b" | sha256sum | awk '{print $1}')
    [ "$WANT_BOOT" = "$GOT_BOOT" ] && ok "install_boot_b_verified" || bad "install_boot_b_verified" "mismatch"
else
    bad "install_full" "$(cat "$SUB/out")"
fi

# 9. Tampered file refused fail-closed
cp "$KIT/linux/boot.img" "$SUB/boot.orig"
printf 'TAMPERED' >> "$KIT/linux/boot.img"
if KAERU_SPARSE_WRITER="$BIN" KAERU_PROC_MOUNTS="$SUB/empty_mounts" sh "$SCRIPT" --verify "$KIT" >"$SUB/out" 2>&1; then
    bad "refuse_tampered" "accepted tampered kit"
else
    ok "refuse_tampered"
fi
cp "$SUB/boot.orig" "$KIT/linux/boot.img"

# 10. Unset login password in PUBLIC.txt refused
cp "$KIT/linux/PUBLIC.txt" "$SUB/pub.orig"
printf 'Distro: nethunter\nLogin password: unset\n' > "$KIT/linux/PUBLIC.txt"
if KAERU_SPARSE_WRITER="$BIN" KAERU_PROC_MOUNTS="$SUB/empty_mounts" sh "$SCRIPT" --verify "$KIT" >"$SUB/out" 2>&1; then
    bad "refuse_unset_password" "accepted unset password"
else
    ok "refuse_unset_password"
fi
cp "$SUB/pub.orig" "$KIT/linux/PUBLIC.txt"

# 11. Symlink & traversal refused
mv "$KIT/linux/boot.img" "$SUB/boot.real"
ln -s "$SUB/boot.real" "$KIT/linux/boot.img"
if KAERU_SPARSE_WRITER="$BIN" KAERU_PROC_MOUNTS="$SUB/empty_mounts" sh "$SCRIPT" --verify "$KIT" >"$SUB/out" 2>&1; then
    bad "refuse_symlink" "accepted symlinked image"
else
    ok "refuse_symlink"
fi
rm -f "$KIT/linux/boot.img"
mv "$SUB/boot.real" "$KIT/linux/boot.img"

cp "$KIT/SHA256SUMS" "$SUB/sums.orig"
printf '%s  ../escape.img\n' "0000000000000000000000000000000000000000000000000000000000000000" >> "$KIT/SHA256SUMS"
if KAERU_SPARSE_WRITER="$BIN" KAERU_PROC_MOUNTS="$SUB/empty_mounts" sh "$SCRIPT" --verify "$KIT" >"$SUB/out" 2>&1; then
    bad "refuse_traversal" "accepted traversal path"
else
    ok "refuse_traversal"
fi
cp "$SUB/sums.orig" "$KIT/SHA256SUMS"

# 12. ryu-sparse-write refuses oversized image against smaller target
dd if=/dev/zero of="$SUB/too_small" bs=4096 count=1 2>/dev/null
if "$BIN" "$SUB/too_small" "$KIT/linux/ryu_linux.simg.part00" "$KIT/linux/ryu_linux.simg.part01" >"$SUB/out" 2>&1; then
    bad "sparse_refuse_small_target" "accepted small target"
else
    ok "sparse_refuse_small_target"
fi

# 13. Regression (#124): multi-part kit inside a path containing spaces works cleanly
SPACE_KIT="$SUB/usb with spaces/KaeruOS/field-kit space test"
mkdir -p "$(dirname "$SPACE_KIT")"
cp -r "$KIT" "$SPACE_KIT"
dd if=/dev/zero of="$SUB/fake_root/parts/ryu_linux" bs=4096 count=4 2>/dev/null
if KAERU_SPARSE_WRITER="$BIN" KAERU_PROC_MOUNTS="$SUB/empty_mounts" sh "$SCRIPT" --list --usb-root "$SUB/usb with spaces" | grep -q "field-kit space test"; then
    ok "list_kit_with_spaces"
else
    bad "list_kit_with_spaces" "failed listing spaced path"
fi
if KAERU_SPARSE_WRITER="$BIN" KAERU_PROC_MOUNTS="$SUB/empty_mounts" sh "$SCRIPT" --install "$SPACE_KIT" --root "$SUB/fake_root" --slot-suffix _a >"$SUB/out" 2>&1; then
    WANT_RAW=$(sha256sum "$RAW_IMG" | awk '{print $1}')
    GOT_RAW=$(sha256sum "$SUB/fake_root/parts/ryu_linux" | awk '{print $1}')
    [ "$WANT_RAW" = "$GOT_RAW" ] && ok "install_multipart_with_spaces" || bad "install_multipart_with_spaces" "hash mismatch"
else
    bad "install_multipart_with_spaces" "$(cat "$SUB/out")"
fi

# 14. Hostile or failing drives, wrong slots. Nothing may be written, except where a line says so.
P="$SUB/fake_root/parts"
fresh() {   # a new copy of the good kit in $K, blank target partitions
    K="$SUB/hostile/KaeruOS/field-kit-x"
    rm -rf "$SUB/hostile"; mkdir -p "$(dirname "$K")"; cp -r "$KIT" "$K"
    for _f in boot_b init_boot_b vbmeta_b; do dd if=/dev/zero of="$P/$_f" bs=4096 count=1 2>/dev/null; done
    dd if=/dev/zero of="$P/ryu_linux" bs=4096 count=4 2>/dev/null
    cp "$KIT/linux/vbmeta.img" "$P/vbmeta_a"
}
resum() { (cd "$K" && sha256sum linux/*.img linux/*.part* > SHA256SUMS); }
targets() { cat "$P/boot_b" "$P/init_boot_b" "$P/vbmeta_b" "$P/ryu_linux" "$P/boot_a" | sha256sum; }
install_kit() {
    KAERU_SPARSE_WRITER="${WRITER:-$BIN}" KAERU_PROC_MOUNTS="$SUB/empty_mounts" \
        sh "$SCRIPT" --install "$K" --root "$SUB/fake_root" --slot-suffix _a >"$SUB/out" 2>&1
}
refused() {   # $1 name, $2 text of the message
    _before=$(targets)
    if install_kit; then bad "$1" "installed"
    elif [ "$_before" != "$(targets)" ]; then bad "$1" "something was written"
    elif ! grep -q "$2" "$SUB/out"; then bad "$1" "$(cat "$SUB/out")"
    elif [ -n "$(ls -A "$KAERU_STAGE_ROOT" 2>/dev/null)" ]; then bad "$1" "temporary copy left behind"
    else ok "$1"; fi
}
fresh; install_kit && ok "hostile_baseline_installs" || bad "hostile_baseline_installs" "$(cat "$SUB/out")"
[ -z "$(ls -A "$KAERU_STAGE_ROOT")" ] && ok "stage_removed" || bad "stage_removed" "left behind"
install_kit && ok "reinstall_over_linux" || bad "reinstall_over_linux" "$(cat "$SUB/out")"

fresh; printf 'ANDROID!stock' | dd of="$P/boot_b" conv=notrunc 2>/dev/null; refused "refuse_android_slot" "holds Android"
fresh; printf 'garbage' | dd of="$P/boot_b" conv=notrunc 2>/dev/null; refused "refuse_unknown_slot" "cannot be read"
fresh; printf 'short' > "$P/boot_b"; refused "refuse_unreadable_slot" "cannot be read"
fresh; echo extra > "$K/linux/dtbo.img"
cp "$P/boot_b" "$P/dtbo_b"; ln -sfn "$P/dtbo_b" "$SUB/fake_root/dev/block/by-name/dtbo_b"
refused "refuse_unlisted_image" "does not list linux/dtbo.img"
fresh; echo extra > "$K/linux/ryu_linux.simg.part02"; refused "refuse_unlisted_rootfs_part" "does not list linux/ryu_linux.simg.part02"
fresh; head -c 5000 /dev/zero > "$K/linux/init_boot.img"; resum; refused "refuse_image_too_large" "exceeds target size"
fresh; printf 'ANDROID!stock' | cat - /dev/zero | head -c 4096 > "$K/linux/boot.img"; resum; refused "refuse_android_boot_image" "not a Linux boot image"
fresh; printf 'x' >> "$K/linux/ryu_linux.simg.part01"; resum; refused "refuse_trailing_sparse_data" "nothing written"
fresh; head -c -1 "$KIT/linux/ryu_linux.simg.part01" > "$K/linux/ryu_linux.simg.part01"; resum; refused "refuse_truncated_sparse" "nothing written"
fresh; mv "$P/vbmeta_b" "$P/vbmeta_b.gone"; refused "refuse_missing_partition" "partition not found"; mv "$P/vbmeta_b.gone" "$P/vbmeta_b"

# A locked phone keeps the higher rollback index, so both slots must have the same.
mkdir -p "$SUB/bin"
printf '#!/bin/sh\n[ "$1" = ro.boot.verifiedbootstate ] && cat "%s/state"\n' "$SUB" > "$SUB/bin/getprop"; chmod +x "$SUB/bin/getprop"
OLD_PATH=$PATH; PATH="$SUB/bin:$PATH"
echo green > "$SUB/state"
fresh; printf '\006' | dd of="$P/vbmeta_a" bs=1 seek=119 conv=notrunc 2>/dev/null; refused "refuse_locked_rollback_differs" "rollback index"
fresh; install_kit && ok "locked_same_rollback" || bad "locked_same_rollback" "$(cat "$SUB/out")"
echo orange > "$SUB/state"
fresh; printf '\006' | dd of="$P/vbmeta_a" bs=1 seek=119 conv=notrunc 2>/dev/null
install_kit && ok "unlocked_other_rollback" || bad "unlocked_other_rollback" "$(cat "$SUB/out")"
PATH=$OLD_PATH

# The drive changes after the check: the rootfs is written, but the boot images must not follow.
printf '#!/bin/sh\nprintf X | dd of="%s" bs=1 seek=200 conv=notrunc 2>/dev/null\nexec "%s" "$@"\n' \
    "$SUB/hostile/KaeruOS/field-kit-x/linux/ryu_linux.simg.part00" "$BIN" > "$SUB/bin/evil-writer"
chmod +x "$SUB/bin/evil-writer"
fresh; WRITER="$SUB/bin/evil-writer"; _boots=$(cat "$P/boot_b" "$P/vbmeta_b" | sha256sum)
if install_kit; then bad "refuse_rootfs_changed_after_check" "installed"
elif [ "$_boots" != "$(cat "$P/boot_b" "$P/vbmeta_b" | sha256sum)" ]; then bad "refuse_rootfs_changed_after_check" "boot images written"
else ok "refuse_rootfs_changed_after_check"; fi
# And the other way: a boot image that changes while the rootfs is written comes from the checked copy.
printf '#!/bin/sh\nprintf X | dd of="%s" bs=1 seek=200 conv=notrunc 2>/dev/null\nexec "%s" "$@"\n' \
    "$SUB/hostile/KaeruOS/field-kit-x/linux/boot.img" "$BIN" > "$SUB/bin/evil-writer"
fresh; install_kit || bad "boot_image_from_checked_copy" "$(cat "$SUB/out")"
cmp -s "$KIT/linux/boot.img" "$P/boot_b" && ok "boot_image_from_checked_copy" || bad "boot_image_from_checked_copy" "changed image written"
WRITER=""

# The running slot can only be overridden in a test root.
if KAERU_PROC_MOUNTS="$SUB/empty_mounts" sh "$SCRIPT" --install "$KIT" --dry-run --slot-suffix _a >"$SUB/out" 2>&1; then
    bad "slot_override_needs_root" "accepted"
else grep -q 'needs --root' "$SUB/out" && ok "slot_override_needs_root" || bad "slot_override_needs_root" "$(cat "$SUB/out")"; fi

echo "usb-linux tests: $PASS passed, $FAIL failed"
[ "$FAIL" -eq 0 ]
