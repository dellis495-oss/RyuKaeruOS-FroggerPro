#!/system/bin/sh
# SPDX-License-Identifier: GPL-3.0-only
# Tests for ryubox-import.sh with stubbed root, block device size, loop and mount (no device
# needed; nothing is mounted for real).
#   sh ryubox-import-test.sh <path/to/chroots>
SRCDIR="$1"
[ -f "$SRCDIR/ryubox-import.sh" ] || { echo "usage: $0 <chroots dir>" >&2; exit 2; }
T=$(mktemp -d) || exit 2
T=$(cd "$T" && pwd -P)
trap 'rm -rf "$T"' EXIT
FAILED=0
pass() { echo "PASS $1"; }
fail() { echo "FAIL $1: $2"; FAILED=1; }

# Any real block device stands in for ryu_linux ([ -b ] only); stubs answer every other call.
BLK=$(ls /dev/loop0 /dev/sda /dev/nvme0n1 /dev/vda /dev/block/sda 2>/dev/null | head -n 1)
[ -n "$BLK" ] || { echo "SKIP no block device to stand in for ryu_linux"; exit 0; }

mkdir -p "$T/bin" "$T/scripts" "$T/fixture/etc" "$T/fixture/home/ryu/RyuBox"
cp "$SRCDIR/ryubox-import.sh" "$SRCDIR/ba-common.sh" "$T/scripts/"
echo 'ID=kali' > "$T/fixture/etc/os-release"
for c in ba-create.sh parrot-create.sh alpine-create.sh; do
    cat > "$T/scripts/$c" <<EOS
#!/bin/sh
echo "CREATE $c \$*" >> "$T/created"
EOS
done
cat > "$T/bin/id" <<'EOS'
#!/bin/sh
if [ "$1" = -u ]; then echo 0; else /usr/bin/id "$@"; fi
EOS
cat > "$T/bin/blockdev" <<'EOS'
#!/bin/sh
echo "${FAKE_RYU_LINUX_BYTES:-48318382080}"
EOS
cat > "$T/bin/losetup" <<EOS
#!/bin/sh
echo "\$*" >> "$T/losetup.args"
case "\$1" in -d) exit 0 ;; esac
echo "$BLK"
EOS
cat > "$T/bin/od" <<'EOS'
#!/bin/sh
# Never read the stand-in device. Simulate the byte offsets requested by read_hex.
case "${FAKE_HEADER:-plain}:$4" in
    primary:0) echo '4c 55 4b 53 ba be' ;;
    secondary:16384) echo '53 4b 55 4c ba be' ;;
    short:32768) echo '00' ;;
    unreadable:0) exit 1 ;;
    unknown:1080) echo '00 00' ;;
    *:1080) echo '53 ef' ;;
    *) echo '00 00 00 00 00 00' ;;
esac
EOS
cat > "$T/bin/mount" <<EOS
#!/bin/sh
echo "\$*" > "$T/mount.args"
for last; do :; done
cp -R "$T/fixture/." "\$last/"
EOS
cat > "$T/bin/umount" <<'EOS'
#!/bin/sh
exit 0
EOS
chmod 755 "$T/bin/"* "$T/scripts/"*

# Use bash on hosts where /bin/sh lacks Android mksh's pipefail.
TEST_SHELL=sh
if ! (set -o pipefail) 2>/dev/null; then TEST_SHELL=bash; fi
run() {
    rm -f "$T/created"
    PATH="$T/bin:$PATH" BA_IN_GLOBAL_NS=1 BA_DIR="$T/chroots" RYU_LINUX_DEV="$BLK" \
        "$TEST_SHELL" "$T/scripts/ryubox-import.sh" "$@" > "$T/out" 2>&1
}
fresh() { rm -rf "$T/chroots" "$T/losetup.args"; mkdir -p "$T/chroots"; }
put() { (cd "$T/fixture/home/ryu/RyuBox" && echo "$2" > "$1" && sha256sum "$1" > "$1.sha256"); }

put blackarch-rootfs-20261201-000000.tar.gz old
put blackarch-rootfs-20261217-120000.tar.gz new

fresh
if run blackarch \
    && grep -q "CREATE ba-create.sh $T/chroots/import/blackarch-rootfs-20261217-120000.tar.gz" "$T/created" \
    && grep -q -- "-r " "$T/losetup.args" && grep -q "ro,noload" "$T/mount.args" \
    && [ ! -e "$T/chroots/import/blackarch-rootfs-20261217-120000.tar.gz" ]; then
    pass newest_readonly_and_cleanup; else fail newest_readonly_and_cleanup "$(cat "$T/out")"; fi

fresh
if run blackarch blackarch-rootfs-20261201-000000.tar.gz 16G \
    && grep -q "20261201-000000.tar.gz 16G" "$T/created"; then
    pass named_and_size; else fail named_and_size "$(cat "$T/out")"; fi

for bad in ../etc/passwd parrot-rootfs-1.tar.gz .hidden "a b" blackarch-rootfs-x.tar; do
    fresh
    if run blackarch "$bad"; then fail "refuse $bad" "accepted"
    elif [ -e "$T/created" ]; then fail "refuse $bad" "created"
    else pass "refuse $bad"; fi
done

echo tampered > "$T/fixture/home/ryu/RyuBox/blackarch-rootfs-20261217-120000.tar.gz"
fresh
if run blackarch; then fail sha_mismatch "accepted"
elif grep -q "sha256 mismatch" "$T/out" && [ ! -e "$T/created" ]; then pass sha_mismatch
else fail sha_mismatch "$(cat "$T/out")"; fi

fresh
if run parrot; then fail missing_archive "accepted"
elif grep -q "export-rootfs parrot" "$T/out"; then pass missing_archive
else fail missing_archive "$(cat "$T/out")"; fi

fresh
if run kali; then fail unknown_box "accepted"; else pass unknown_box; fi

# Root loop size follows the partition: 45 GiB now, 55 GiB after the grow.
put blackarch-rootfs-20261217-120000.tar.gz new
fresh
if run blackarch && grep -q -- "-S $((11671547 * 4096))" "$T/losetup.args"; then
    pass root_size_45g; else fail root_size_45g "$(cat "$T/out" "$T/losetup.args" 2>/dev/null)"; fi
fresh
if FAKE_RYU_LINUX_BYTES=59055800320 run blackarch && grep -q -- "-S $((14292987 * 4096))" "$T/losetup.args"; then
    pass root_size_55g; else fail root_size_55g "$(cat "$T/out" "$T/losetup.args" 2>/dev/null)"; fi
fresh
if FAKE_RYU_LINUX_BYTES=53687091200 run blackarch; then fail other_size "accepted 50 GiB"
elif grep -q "not a 45 or 55 GiB" "$T/out" && [ ! -e "$T/losetup.args" ]; then pass other_size
else fail other_size "$(cat "$T/out")"; fi

fresh
: > "$T/chroots/alpine.img"
if run alpine; then fail existing_image "accepted"
elif grep -q "already exists" "$T/out"; then pass existing_image
else fail existing_image "$(cat "$T/out")"; fi

for header in primary secondary short unreadable unknown; do
    fresh
    rm -f "$T/mount.args"
    if FAKE_HEADER=$header run blackarch || [ -e "$T/mount.args" ] || [ -e "$T/created" ]; then
        fail "$header" "expected refusal before mount"
    elif grep -q -- "^-d " "$T/losetup.args"; then pass "$header"
    else fail "$header" "loop not released"; fi
done
refuse_path() {
    if run blackarch || [ -e "$T/created" ]; then fail "$1" "archive imported"
    elif grep -q "$2" "$T/out"; then pass "$1"
    else fail "$1" "$(cat "$T/out")"; fi
}
boxdir="$T/fixture/home/ryu/RyuBox"
archive="$boxdir/blackarch-rootfs-20261217-120000.tar.gz"
fresh
mv "$archive.sha256" "$T/real.sha256"
ln -s "$T/real.sha256" "$archive.sha256"
refuse_path checksum_link "regular checksum"
rm "$archive.sha256"
mv "$T/real.sha256" "$archive.sha256"
fresh
mv "$archive" "$T/real.tar.gz"
ln -s "$T/real.tar.gz" "$archive"
refuse_path archive_link "regular archive"
rm "$archive"
mv "$T/real.tar.gz" "$archive"
fresh
mv "$boxdir" "$T/exports"
ln -s "$T/exports" "$boxdir"
refuse_path source_link "refusing symlink"
rm "$boxdir"
mv "$T/exports" "$boxdir"
fresh
ln -s "$T/fixture" "$T/chroots/import"
refuse_path import_link "refusing symlink"
fresh
badname="blackarch-rootfs-z
new.tar.gz"
put "$badname" unsafe
refuse_path newline_name "plain file name"
exit $FAILED
