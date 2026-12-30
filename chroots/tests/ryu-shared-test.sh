#!/bin/sh
# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: GPL-3.0-only
# Offline host tests for ryu-shared.sh and ba-common.sh shared image resolution.
#   sh ryu-shared-test.sh <path/to/chroots>
SRCDIR="$1"
[ -f "$SRCDIR/ryu-shared.sh" ] || { echo "usage: $0 <chroots dir>" >&2; exit 2; }
T=$(mktemp -d) || exit 2
T=$(cd "$T" && pwd -P)
trap 'rm -rf "$T"' EXIT
FAILED=0
pass() { echo "PASS $1"; }
fail() { echo "FAIL $1: $2"; FAILED=1; }

BLK=$(ls /dev/loop0 /dev/sda /dev/nvme0n1 /dev/vda /dev/block/sda 2>/dev/null | head -n 1)
[ -n "$BLK" ] || { echo "SKIP no block device to stand in for ryu_linux"; exit 0; }

mkdir -p "$T/bin" "$T/scripts" "$T/chroots" "$T/shared"
cp "$SRCDIR/ryu-shared.sh" "$SRCDIR/ba-common.sh" "$T/scripts/"
chmod 755 "$T/scripts/ryu-shared.sh"

# Stub umount helper script next to ryu-shared.sh
cat > "$T/scripts/ba-umount.sh" <<EOS
#!/bin/sh
echo "BA_UMOUNT CHROOT=\$CHROOT BA_IMG=\$BA_IMG BA_KEEP_IMAGE=\$BA_KEEP_IMAGE \$*" >> "$T/umount.log"
EOS
chmod 755 "$T/scripts/ba-umount.sh"

cat > "$T/bin/id" <<'EOS'
#!/bin/sh
if [ "$1" = -u ]; then echo 0; else /usr/bin/id "$@"; fi
EOS
cat > "$T/bin/blockdev" <<'EOS'
#!/bin/sh
echo "${FAKE_DISK_BYTES:-59055800320}"
EOS
cat > "$T/bin/losetup" <<EOS
#!/bin/sh
echo "losetup \$*" >> "$T/calls.log"
case "\$1" in -d) exit 0 ;; esac
echo "$BLK"
EOS
# dmctl keeps its devices as files in $T/dm. "getpath" answers only for one that exists.
mkdir -p "$T/dm"
cat > "$T/bin/dmctl" <<EOS
#!/bin/sh
echo "dmctl \$*" >> "$T/calls.log"
case "\$1" in
    create) [ ! -e "$T/dm/\$2" ] && : > "$T/dm/\$2" ;;
    getpath) [ -e "$T/dm/\$2" ] && echo "$BLK" ;;
    delete) rm "$T/dm/\$2" ;;
esac
EOS
cat > "$T/bin/od" <<'EOS'
#!/bin/sh
# Simulate GPT fields on $DEV (offsets 4096, 8464, 8480, 8488) and p3 loop headers (0, 16384, 1080).
case "$4" in
    4096)
        echo "${FAKE_GPT_MAGIC:-45 46 49 20 50 41 52 54}" ;;
    8464)
        if [ "${FAKE_NO_P3:-0}" = 1 ]; then
            echo "00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00"
        else
            echo "ad 4e 0e db cc e2 47 5a 92 b5 17 df 8c 64 5e b2"
        fi ;;
    8480) echo "00 00 78 00 00 00 00 00" ;;
    8488) echo "fa ff db 00 00 00 00 00" ;;
    0)
        if [ "${FAKE_P3_STATE:-empty}" = luks ]; then echo "4c 55 4b 53 ba be"
        else echo "00 00 00 00 00 00"; fi ;;
    16384) echo "00 00 00 00 00 00" ;;
    1080) echo "00 00" ;;
    *) echo "00 00 00 00 00 00" ;;
esac
EOS
cat > "$T/bin/cryptsetup" <<EOS
#!/bin/sh
echo "cryptsetup \$*" >> "$T/calls.log"
case "\$*" in
    *--key-file=-*)
        cat > "$T/stdin.pass" ;;
esac
exit 0
EOS
cat > "$T/bin/mke2fs" <<EOS
#!/bin/sh
echo "mke2fs \$*" >> "$T/calls.log"
exit 0
EOS
cat > "$T/bin/mount" <<EOS
#!/bin/sh
echo "mount \$*" >> "$T/calls.log"
exit 0
EOS
cat > "$T/bin/umount" <<EOS
#!/bin/sh
echo "umount \$*" >> "$T/calls.log"
exit 0
EOS
cat > "$T/bin/df" <<'EOS'
#!/bin/sh
echo "Filesystem 1K-blocks Used Available Use% Mounted on"
echo "/dev/mapper/ryu-shared 26000000 1000000 25000000 4% /data/local/ryu-shared"
EOS
cat > "$T/bin/du" <<'EOS'
#!/bin/sh
echo "512000 $2"
EOS
cat > "$T/bin/e2fsck" <<'EOS'
#!/bin/sh
exit 0
EOS
cat > "$T/bin/chcon" <<'EOS'
#!/bin/sh
exit 0
EOS
chmod 755 "$T/bin/"*

run() {
    rm -f "$T/calls.log" "$T/umount.log" "$T/stdin.pass"
    PATH="$T/bin:$PATH" BA_IN_GLOBAL_NS=1 BA_DIR="$T/chroots" \
        RYU_LINUX_DEV="$BLK" RYU_SHARED_MNT="$T/shared" RYU_SHARED_MAPPER="ryu-shared-test-nonexistent" \
        sh "$T/scripts/ryu-shared.sh" "$@" > "$T/out" 2>&1
}

# 1. status: uninitialized
if run status && grep -q '^state=uninitialized$' "$T/out"; then
    pass status_uninitialized
else fail status_uninitialized "$(cat "$T/out")"; fi

# Android's SELinux policy does not let the kernel read ryu_linux behind a loop device, so
# p3 must be mapped with device-mapper, at the exact place, and status must not write or leave it open.
LINEAR="linear 0 52428760 $BLK 62914560"
if grep -q losetup "$T/calls.log"; then fail status_uses_no_loop "$(cat "$T/calls.log")"; else pass status_uses_no_loop; fi
if grep -q "^dmctl create ryu-shared-p3-ro -ro $LINEAR\$" "$T/calls.log"; then pass status_maps_p3_readonly
else fail status_maps_p3_readonly "$(cat "$T/calls.log")"; fi
if [ -z "$(ls "$T/dm")" ]; then pass status_leaves_nothing_open; else fail status_leaves_nothing_open "$(ls "$T/dm")"; fi

# 2. status: locked
if FAKE_P3_STATE=luks run status && grep -q '^state=locked$' "$T/out"; then
    pass status_locked
else fail status_locked "$(cat "$T/out")"; fi

# 3. status: missing p3 (old 2-partition 55 GiB layout)
if FAKE_NO_P3=1 run status && grep -q '^state=absent$' "$T/out" && grep -q 'PARTUUID mismatch' "$T/out"; then
    pass status_no_p3
else fail status_no_p3 "$(cat "$T/out")"; fi

# 4. status: wrong 45 GiB size
if FAKE_DISK_BYTES=48318382080 run status && grep -q '^state=absent$' "$T/out"; then
    pass status_wrong_size
else fail status_wrong_size "$(cat "$T/out")"; fi

# 5. init refuses short passphrase (<12 chars)
if printf 'shortpass\n' | PATH="$T/bin:$PATH" BA_IN_GLOBAL_NS=1 BA_DIR="$T/chroots" \
    RYU_LINUX_DEV="$BLK" RYU_SHARED_MNT="$T/shared" RYU_SHARED_MAPPER="ryu-shared-test-nonexistent" \
    sh "$T/scripts/ryu-shared.sh" --stdin init > "$T/out" 2>&1; then
    fail init_short_pass "accepted"
elif grep -q 'at least 12' "$T/out"; then pass init_short_pass
else fail init_short_pass "$(cat "$T/out")"; fi

# 6. init refuses existing LUKS header without --force-wipe
if printf 'very-long-test-passphrase\n' | PATH="$T/bin:$PATH" BA_IN_GLOBAL_NS=1 BA_DIR="$T/chroots" \
    FAKE_P3_STATE=luks RYU_LINUX_DEV="$BLK" RYU_SHARED_MNT="$T/shared" RYU_SHARED_MAPPER="ryu-shared-test-nonexistent" \
    sh "$T/scripts/ryu-shared.sh" --stdin init > "$T/out" 2>&1; then
    fail init_refuse_existing "accepted"
elif grep -q 'already contains luks' "$T/out"; then pass init_refuse_existing
else fail init_refuse_existing "$(cat "$T/out")"; fi

# 7. init succeeds without leaking passphrase in argv (and refuses symlink mnt)
ln -s "$T/shared" "$T/symlink-mnt"
if PATH="$T/bin:$PATH" BA_IN_GLOBAL_NS=1 BA_DIR="$T/chroots" \
    RYU_LINUX_DEV="$BLK" RYU_SHARED_MNT="$T/symlink-mnt" RYU_SHARED_MAPPER="ryu-shared-test-nonexistent" \
    sh "$T/scripts/ryu-shared.sh" init > "$T/out" 2>&1; then
    fail init_refuse_symlink "accepted"
elif grep -q 'refusing symlink' "$T/out"; then pass init_refuse_symlink
else fail init_refuse_symlink "$(cat "$T/out")"; fi

# 8. init passes passphrase via stdin only (never argv)
SECRET="super-secret-passphrase-1234"
rm -f "$T/calls.log" "$T/stdin.pass"
# Provide a fake mapper path appearing after cryptsetup open
mkdir -p "$T/fake-mapper"
cat > "$T/bin/cryptsetup" <<EOS
#!/bin/sh
echo "cryptsetup \$*" >> "$T/calls.log"
case "\$*" in *--key-file=-*) cat > "$T/stdin.pass" ;; esac
exit 0
EOS
chmod 755 "$T/bin/cryptsetup"
# Note: host doesn't let us create /dev/mapper/ryu-shared-test-nonexistent, so verify argv/stdin cleanly up to mapper check
printf '%s\n' "$SECRET" | PATH="$T/bin:$PATH" BA_IN_GLOBAL_NS=1 BA_DIR="$T/chroots" \
    RYU_LINUX_DEV="$BLK" RYU_SHARED_MNT="$T/shared" RYU_SHARED_MAPPER="ryu-shared-test-nonexistent" \
    sh "$T/scripts/ryu-shared.sh" --stdin init > "$T/out" 2>&1 || true
if grep -q 'luksFormat' "$T/calls.log" && grep -q 'aes-xts-plain64' "$T/calls.log" \
    && grep -q 'sector-size 4096' "$T/calls.log" && ! grep -q "$SECRET" "$T/calls.log" \
    && [ "$(cat "$T/stdin.pass")" = "$SECRET" ]; then
    pass init_stdin_no_leak
else fail init_stdin_no_leak "calls=$(cat "$T/calls.log") out=$(cat "$T/out")"; fi

if grep -q losetup "$T/calls.log"; then fail init_uses_no_loop "$(cat "$T/calls.log")"; else pass init_uses_no_loop; fi
if grep -q "^dmctl create ryu-shared-p3 $LINEAR\$" "$T/calls.log"; then pass init_maps_p3
else fail init_maps_p3 "$(cat "$T/calls.log")"; fi
if [ -z "$(ls "$T/dm")" ]; then pass failed_init_leaves_nothing_open; else fail failed_init_leaves_nothing_open "$(ls "$T/dm")"; fi

# 9. ba-common.sh resolves BA_IMG from shared vault when mounted, falls back when not
mkdir -p "$T/shared/chroots"
: > "$T/shared/chroots/blackarch.img"
: > "$T/shared/chroots/kali.img"
res_unmounted=$(CHROOT=blackarch BA_DIR="$T/chroots" BA_SHARED_MNT="$T/not-mounted" sh -c ". '$T/scripts/ba-common.sh'; echo \"\$BA_IMG|\$BA_IMG_SHARED\"")
if [ "$res_unmounted" = "$T/chroots/blackarch.img|0" ]; then
    pass ba_common_local_fallback
else fail ba_common_local_fallback "$res_unmounted"; fi

# Stub awk so ba_is_mounted reports $T/shared as mounted when ba-common.sh is sourced
cat > "$T/bin/awk" <<EOS
#!/bin/sh
if [ "\$1" = "-v" ] && [ "\$2" = "m=$T/shared" ]; then exit 0; fi
exec /usr/bin/awk "\$@"
EOS
chmod 755 "$T/bin/awk"
res_ba=$(PATH="$T/bin:$PATH" CHROOT=blackarch BA_DIR="$T/chroots" BA_SHARED_MNT="$T/shared" sh -c ". '$T/scripts/ba-common.sh'; echo \"\$BA_IMG|\$BA_IMG_SHARED\"")
if [ "$res_ba" = "$T/shared/chroots/blackarch.img|1" ]; then
    pass ba_common_shared_resolution
else fail ba_common_shared_resolution "$res_ba"; fi

res_kali_shared=$(PATH="$T/bin:$PATH" CHROOT=kali BA_DIR="$T/chroots" BA_SHARED_MNT="$T/shared" sh -c ". '$T/scripts/ba-common.sh'; echo \"\$BA_IMG|\$BA_IMG_SHARED|\$BA_KEEP_IMAGE\"")
if [ "$res_kali_shared" = "$T/shared/chroots/kali.img|1|0" ]; then
    pass ba_common_kali_keep_shared
else fail ba_common_kali_keep_shared "$res_kali_shared"; fi

# Verify Kali BA_KEEP_IMAGE is 1 locally
res_kali_local=$(CHROOT=kali BA_DIR="$T/chroots" BA_SHARED_MNT="$T/not-mounted" sh -c ". '$T/scripts/ba-common.sh'; echo \"\$BA_KEEP_IMAGE\"")
if [ "$res_kali_local" = 1 ]; then
    pass ba_common_kali_keep_local
else fail ba_common_kali_keep_local "$res_kali_local"; fi

# Sending files between the systems. awk is still the stub that says the vault is mounted.
IN="$T/shared/inbox"
printf '#!/bin/sh\nexit 0\n' > "$T/bin/chown"; chmod 755 "$T/bin/chown"
check() { if [ "$2" = "$3" ]; then pass "$1"; else fail "$1" "got '$2', want '$3'"; fi; }
printf 'hello' | run put 0a1b
check put_is_hidden "$(ls "$IN/linux")" ""
run commit 0a1b 5 "my photo.jpg"
check commit_name "$(cat "$T/out")" "sent=my photo.jpg"
check commit_content "$(cat "$IN/linux/my photo.jpg")" hello
printf 'other' | run put 0a1c
run commit 0a1c 5 "my photo.jpg"
check commit_keeps_existing "$(cat "$IN/linux/my photo.jpg") $(cat "$IN/linux/my photo (1).jpg")" "hello other"
printf 'cut' | run put 0a1d
if run commit 0a1d 9 cut.bin; then fail commit_refuses_short accepted; else pass commit_refuses_short; fi
check commit_drops_short "$(ls -A "$IN/linux" | grep -c -e cut -e sending)" 0
printf 'x' | run put 0a1e
for bad in ../evil .hidden a/b "" "two
lines"; do
    if run commit 0a1e 1 "$bad"; then fail "commit_refuses_name" "$bad"; else pass commit_refuses_name; fi
done
if run put ../x < /dev/null; then fail put_refuses_id accepted; else pass put_refuses_id; fi
printf 'from linux' > "$IN/android/note one.txt"
ln -s /etc/passwd "$IN/android/link"
run inbox
check inbox_lists_files_only "$(cat "$T/out")" "10 note one.txt"
run fetch "note one.txt"
check fetch "$(cat "$T/out")" "from linux"
if run fetch link; then fail fetch_refuses_link accepted; else pass fetch_refuses_link; fi
run drop "note one.txt"
if [ ! -e "$IN/android/note one.txt" ]; then pass drop; else fail drop "still there"; fi
rm -f "$T/bin/awk" "$T/bin/chown"
rm -rf "$IN"
if printf 'x' | run put 0a1f; then fail locked_refused accepted; else pass locked_refused; fi
if [ ! -e "$IN" ]; then pass locked_writes_nothing; else fail locked_writes_nothing "$(ls "$IN")"; fi

# Verify shell syntax of all edited chroot scripts
for s in "$SRCDIR/ryu-shared.sh" "$SRCDIR/ba-common.sh" "$SRCDIR/ba-mount.sh" "$SRCDIR/ba-umount.sh"; do
    if sh -n "$s" 2>"$T/out"; then pass "syntax_$(basename "$s")"
    else fail "syntax_$(basename "$s")" "$(cat "$T/out")"; fi
done

# Cross-slot handoff & boot intent (Shared Contracts #27)
MNT="$T/shared"
mkdir -p "$MNT" "$T/hscripts"
echo "dev $MNT ext4 rw 0 0" > "$T/mounts"
cp "$SRCDIR/ryu-shared.sh" "$T/hscripts/ryu-shared.sh"
sed "s|/proc/mounts|$T/mounts|g" "$SRCDIR/ba-common.sh" > "$T/hscripts/ba-common.sh"
cat > "$T/bin/awk" <<'AWK'
#!/bin/sh
exec /usr/bin/awk "$@"
AWK
chmod +x "$T/bin/awk"
run_mounted() {
    env PATH="$T/bin:$PATH" RYU_LINUX_DEV="$DEV" RYU_SHARED_MNT="$MNT" RYU_CRYPTSETUP="$CS" \
        sh "$T/hscripts/ryu-shared.sh" "$@" >"$T/out" 2>"$T/err"
}

if printf 'hello "world"\nline2' | run_mounted handoff-put clipboard; then pass handoff_put
else fail handoff_put "$(cat "$T/err")"; fi
check handoff_mode "$(stat -c '%a' "$MNT/handoff/pending.json")" "600"
if run_mounted handoff-get; then
    grep -q '"kind":"clipboard"' "$T/out" && grep -q '"origin":"android"' "$T/out" && grep -q 'hello \\"world\\"\\nline2' "$T/out" \
        && pass handoff_get || fail handoff_get "$(cat "$T/out")"
else fail handoff_get "$(cat "$T/err")"; fi
if [ ! -e "$MNT/handoff/pending.json" ]; then pass handoff_deleted_on_read; else fail handoff_deleted_on_read "still present"; fi
if run_mounted handoff-get; then fail handoff_second_get "should fail"; else pass handoff_second_get; fi
if printf 'bad' | run_mounted handoff-put shell; then fail handoff_refuses_bad_kind "accepted"; else pass handoff_refuses_bad_kind; fi
# Expired handoff is deleted and rejected
mkdir -p "$MNT/handoff"
printf '{"v":1,"kind":"url","text":"https://example.com","created_at":1,"ttl_sec":10,"origin":"linux"}\n' > "$MNT/handoff/pending.json"
if run_mounted handoff-get; then fail handoff_expired "accepted"; else pass handoff_expired; fi
if [ ! -e "$MNT/handoff/pending.json" ]; then pass handoff_expired_deleted; else fail handoff_expired_deleted "still present"; fi
# Symlink refused
ln -s /etc/passwd "$MNT/handoff/pending.json"
if run_mounted handoff-get; then fail handoff_refuses_symlink "accepted"; else pass handoff_refuses_symlink; fi
rm -f "$MNT/handoff/pending.json"

# Boot intent
if run_mounted boot-intent-set linux dark notes; then pass boot_intent_set
else fail boot_intent_set "$(cat "$T/err")"; fi
check boot_intent_mode "$(stat -c '%a' "$MNT/handoff/boot-intent.json")" "600"
if run_mounted boot-intent-read; then
    grep -q '"target_os":"linux"' "$T/out" && grep -q '"posture":"dark"' "$T/out" && grep -q '"app":"notes"' "$T/out" \
        && pass boot_intent_read || fail boot_intent_read "$(cat "$T/out")"
else fail boot_intent_read "$(cat "$T/err")"; fi
if [ ! -e "$MNT/handoff/boot-intent.json" ]; then pass boot_intent_deleted_on_read; else fail boot_intent_deleted_on_read "still present"; fi
if run_mounted boot-intent-set linux "dark;id" notes; then fail boot_intent_refuses_posture "accepted"; else pass boot_intent_refuses_posture; fi
if run_mounted boot-intent-set linux dark "/bin/sh"; then fail boot_intent_refuses_app "accepted"; else pass boot_intent_refuses_app; fi
# Also accepts Linux kaeru-prefixed canonical app IDs
if run_mounted boot-intent-set linux hardened kaeru-pass && run_mounted boot-intent-read && grep -q '"app":"kaeru-pass"' "$T/out"; then
    pass boot_intent_accepts_kaeru_prefix
else fail boot_intent_accepts_kaeru_prefix "$(cat "$T/out") $(cat "$T/err")"; fi
# Tampered HMAC rejected and removed
run_mounted boot-intent-set linux hardened pass || fail boot_intent_tamper_setup "$(cat "$T/err")"
sed -i 's/"hardened"/"dark"/' "$MNT/handoff/boot-intent.json"
if run_mounted boot-intent-read; then fail boot_intent_tamper_rejected "accepted"; else pass boot_intent_tamper_rejected; fi
if [ ! -e "$MNT/handoff/boot-intent.json" ]; then pass boot_intent_tamper_deleted; else fail boot_intent_tamper_deleted "still present"; fi

exit $FAILED
