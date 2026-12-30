#!/bin/sh
# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: GPL-3.0-only
# Offline host tests for ryu-shared.sh and ba-common.sh shared image resolution.
#   sh ryu-shared-test.sh <path/to/chroots>
SRCDIR="$1"
export BA_IN_GLOBAL_NS=1   # no root here, so no move into init's mount namespace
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

# --- Wave 3: Ephemeral HMAC-SHA256 Clipboard / Snippet Bridge ---
CLIP_SECRET='clip-secret-"quotes"-line1
line2	tab'
# 1. Valid round-trip (multi-read when --once not set) + no secret leak in output
if printf '%s' "$CLIP_SECRET" | run_mounted clip-put --slot work --ttl 120 --origin android --label token; then
    if grep -q 'clip-secret' "$T/out" || grep -q 'clip-secret' "$T/err"; then
        fail clip_put_no_leak "secret leaked in output"
    else
        pass clip_put_no_leak
    fi
else
    fail clip_put "$(cat "$T/err")"
fi
check clip_file_mode "$(stat -c '%a' "$MNT/handoff/clip-work.json")" "600"
check clip_key_mode "$(stat -c '%a' "$MNT/handoff/.clip.key")" "600"
if run_mounted clip-get --slot work; then
    grep -q '"origin":"android"' "$T/out" && grep -q '"label":"token"' "$T/out" && grep -q '"once":false' "$T/out" \
        && grep -q '"hmac":"' "$T/out" && ! grep -q 'clip-secret' "$T/out" \
        && pass clip_get_json || fail clip_get_json "$(cat "$T/out")"
else
    fail clip_get_json "$(cat "$T/err")"
fi
if [ -f "$MNT/handoff/clip-work.json" ]; then pass clip_kept_without_once; else fail clip_kept_without_once "removed unexpectedly"; fi
if run_mounted clip-get --slot work --raw; then
    check clip_get_raw "$(cat "$T/out")" "$CLIP_SECRET"
else
    fail clip_get_raw "$(cat "$T/err")"
fi
# 2. clip-get --once wipes even a snippet stored without --once
if run_mounted clip-get --slot work --once --raw; then
    check clip_get_force_once_val "$(cat "$T/out")" "$CLIP_SECRET"
else
    fail clip_get_force_once_val "$(cat "$T/err")"
fi
if [ ! -e "$MNT/handoff/clip-work.json" ]; then pass clip_get_force_once_wiped; else fail clip_get_force_once_wiped "still present"; fi

# 3. clip-put --once auto-wipes on first read
if printf 'ephemeral-one-shot' | run_mounted clip-put --once --ttl 60; then
    pass clip_put_once
else
    fail clip_put_once "$(cat "$T/err")"
fi
if run_mounted clip-get --raw; then
    check clip_put_once_read "$(cat "$T/out")" "ephemeral-one-shot"
else
    fail clip_put_once_read "$(cat "$T/err")"
fi
if [ ! -e "$MNT/handoff/clip-default.json" ]; then pass clip_put_once_wiped; else fail clip_put_once_wiped "still present"; fi
if run_mounted clip-get; then fail clip_put_once_second_get "accepted"; else pass clip_put_once_second_get; fi

# 4. clip-clear removes stored snippet
if printf 'clear-me' | run_mounted clip-put --slot clearme; then
    if run_mounted clip-clear --slot clearme && [ ! -e "$MNT/handoff/clip-clearme.json" ]; then
        pass clip_clear
    else
        fail clip_clear "$(cat "$T/err")"
    fi
else
    fail clip_clear_setup "$(cat "$T/err")"
fi

# 5. TTL expiry refusal and auto-delete (signed payload with created_at=1, ttl_sec=10)
if printf 'expired-secret' | run_mounted clip-put --slot exp --ttl 10; then
    KEY_HEX=$(cat "$MNT/handoff/.clip.key")
    B64=$(printf 'expired-secret' | base64 | tr -d '\r\n ')
    NONCE="00112233445566778899aabbccddeeff"
    MAC=$(printf '1|android|snippet|0|1|10|%s|%s' "$NONCE" "$B64" | python3 -I -c 'import hashlib,hmac,sys; k=sys.argv[1].encode(); print(hmac.new(k,sys.stdin.buffer.read(),hashlib.sha256).hexdigest())' "$KEY_HEX")
    printf '{"v":1,"origin":"android","label":"snippet","once":false,"created_at":1,"ttl_sec":10,"nonce":"%s","data_b64":"%s","hmac":"%s"}\n' \
        "$NONCE" "$B64" "$MAC" > "$MNT/handoff/clip-exp.json"
    chmod 0600 "$MNT/handoff/clip-exp.json"
    if run_mounted clip-get --slot exp; then
        fail clip_ttl_expired "accepted"
    elif grep -q 'expired' "$T/err" && [ ! -e "$MNT/handoff/clip-exp.json" ]; then
        pass clip_ttl_expired_and_deleted
    else
        fail clip_ttl_expired_and_deleted "$(cat "$T/err")"
    fi
else
    fail clip_ttl_setup "$(cat "$T/err")"
fi

# 6. Tamper HMAC refusal and auto-delete (data tampering and metadata tampering)
if printf 'tamper-me' | run_mounted clip-put --slot tamp --ttl 300; then
    GOOD_B64=$(printf 'tamper-me' | base64 | tr -d '\r\n ')
    EVIL_B64=$(printf 'tamper-XX' | base64 | tr -d '\r\n ')
    sed -i "s|$GOOD_B64|$EVIL_B64|" "$MNT/handoff/clip-tamp.json"
    if run_mounted clip-get --slot tamp; then
        fail clip_tamper_data "accepted"
    elif grep -q 'HMAC mismatch' "$T/err" && [ ! -e "$MNT/handoff/clip-tamp.json" ]; then
        pass clip_tamper_data_rejected_and_deleted
    else
        fail clip_tamper_data_rejected_and_deleted "$(cat "$T/err")"
    fi
else
    fail clip_tamper_setup "$(cat "$T/err")"
fi

# 7. Missing HMAC key fails closed and deletes snippet
if printf 'nokey' | run_mounted clip-put --slot nokey --ttl 300; then
    rm -f "$MNT/handoff/.clip.key"
    if run_mounted clip-get --slot nokey; then
        fail clip_missing_key "accepted"
    elif grep -q 'missing clipboard HMAC key' "$T/err" && [ ! -e "$MNT/handoff/clip-nokey.json" ]; then
        pass clip_missing_key_fail_closed
    else
        fail clip_missing_key_fail_closed "$(cat "$T/err")"
    fi
else
    fail clip_missing_key_setup "$(cat "$T/err")"
fi

# 8. Unsafe permissions refused (fail closed)
if printf 'perms' | run_mounted clip-put --slot perm --ttl 300; then
    chmod 0644 "$MNT/handoff/clip-perm.json"
    if run_mounted clip-get --slot perm; then
        fail clip_bad_mode "accepted"
    elif grep -q 'unsafe mode' "$T/err"; then
        pass clip_bad_mode_refused
    else
        fail clip_bad_mode_refused "$(cat "$T/err")"
    fi
    rm -f "$MNT/handoff/clip-perm.json"
else
    fail clip_bad_mode_setup "$(cat "$T/err")"
fi

# 9. Path traversal & symlink refusal
for badslot in ../evil ../../etc/passwd a/b .hidden "bad slot" ""; do
    if printf 'x' | run_mounted clip-put --slot "$badslot"; then
        fail clip_put_refuses_traversal "accepted '$badslot'"
    else
        pass clip_put_refuses_traversal
    fi
    if run_mounted clip-get --slot "$badslot"; then
        fail clip_get_refuses_traversal "accepted '$badslot'"
    else
        pass clip_get_refuses_traversal
    fi
    if run_mounted clip-clear --slot "$badslot"; then
        fail clip_clear_refuses_traversal "accepted '$badslot'"
    else
        pass clip_clear_refuses_traversal
    fi
done
ln -s /etc/passwd "$MNT/handoff/clip-sym.json"
if run_mounted clip-get --slot sym; then fail clip_refuses_symlink_file "accepted"; else pass clip_refuses_symlink_file; fi
if printf 'x' | run_mounted clip-put --slot sym; then fail clip_put_refuses_symlink_file "accepted"; else pass clip_put_refuses_symlink_file; fi
rm -f "$MNT/handoff/clip-sym.json"
rm -f "$MNT/handoff/.clip.key"
ln -s /etc/passwd "$MNT/handoff/.clip.key"
if printf 'x' | run_mounted clip-put --slot symkey; then fail clip_put_refuses_symlink_key "accepted"; else pass clip_put_refuses_symlink_key; fi
if run_mounted clip-get --slot symkey; then fail clip_get_refuses_symlink_key "accepted"; else pass clip_get_refuses_symlink_key; fi
rm -f "$MNT/handoff/.clip.key"

# 10. Oversized snippet refused (>65536 bytes)
if head -c 65537 /dev/zero | run_mounted clip-put --slot big; then
    fail clip_refuses_oversized "accepted"
else
    pass clip_refuses_oversized
fi

# --- Wave 4: Cross-OS Encrypted Vault Backup & Snapshot Manager ---
# 1. Round-trip via stdin and --file, permissions 0600, no content leak
if printf 'opaque-encrypted-vault-bytes-v1' | run_mounted backup-put --app kaeru-pass --origin android --id snap-001; then
    if grep -q 'opaque-encrypted' "$T/out" || grep -q 'opaque-encrypted' "$T/err"; then
        fail backup_put_no_leak "vault bytes leaked in output"
    else
        pass backup_put_no_leak
    fi
else
    fail backup_put_stdin "$(cat "$T/err")"
fi
check backup_bak_mode "$(stat -c '%a' "$MNT/backups/kaeru-pass/snap-001.bak")" "600"
check backup_man_mode "$(stat -c '%a' "$MNT/backups/kaeru-pass/snap-001.manifest.json")" "600"
check backup_key_mode "$(stat -c '%a' "$MNT/backups/.backup.key")" "600"

printf 'opaque-notes-blob-v2' > "$T/src-notes.enc"
if run_mounted backup-put --app kaeru-notes --origin linux --id snap-n01 --file "$T/src-notes.enc"; then
    pass backup_put_file
else
    fail backup_put_file "$(cat "$T/err")"
fi
# Refuse duplicate id overwrite
if printf 'dup' | run_mounted backup-put --app kaeru-pass --id snap-001; then
    fail backup_refuses_dup "accepted"
else
    pass backup_refuses_dup
fi
# Refuse empty snapshot
if printf '' | run_mounted backup-put --app kaeru-pass --id snap-empty; then
    fail backup_refuses_empty "accepted"
else
    pass backup_refuses_empty
fi

# 2. List snapshots (filtered and all)
if run_mounted backup-list --app kaeru-pass; then
    grep -q '"id":"snap-001"' "$T/out" && ! grep -q '"id":"snap-n01"' "$T/out" \
        && pass backup_list_filtered || fail backup_list_filtered "$(cat "$T/out")"
else
    fail backup_list_filtered "$(cat "$T/err")"
fi
if run_mounted backup-list; then
    grep -q '"id":"snap-001"' "$T/out" && grep -q '"id":"snap-n01"' "$T/out" \
        && pass backup_list_all || fail backup_list_all "$(cat "$T/out")"
else
    fail backup_list_all "$(cat "$T/err")"
fi

# 3. Verify OK
if run_mounted backup-verify; then
    grep -q 'checked=2 ok=2 failed=0' "$T/out" && pass backup_verify_ok || fail backup_verify_ok "$(cat "$T/out")"
else
    fail backup_verify_ok "$(cat "$T/out") $(cat "$T/err")"
fi

# 4. Tamper snapshot SHA-256 -> fail-closed
printf 'tampered-bytes!' > "$T/tampered-bak"
cp "$MNT/backups/kaeru-pass/snap-001.bak" "$T/orig-snap-001.bak"
printf 'opaque-encrypted-vault-bytes-XX' > "$MNT/backups/kaeru-pass/snap-001.bak"
chmod 0600 "$MNT/backups/kaeru-pass/snap-001.bak"
if run_mounted backup-verify --app kaeru-pass --id snap-001; then
    fail backup_tamper_sha "accepted"
elif grep -q 'sha256_mismatch' "$T/out"; then
    pass backup_tamper_sha_fails
else
    fail backup_tamper_sha_fails "$(cat "$T/out") $(cat "$T/err")"
fi
cp "$T/orig-snap-001.bak" "$MNT/backups/kaeru-pass/snap-001.bak"
chmod 0600 "$MNT/backups/kaeru-pass/snap-001.bak"

# 5. Tamper manifest HMAC -> fail-closed
cp "$MNT/backups/kaeru-pass/snap-001.manifest.json" "$T/orig-snap-001.man"
sed -i 's/"origin":"android"/"origin":"linux"/' "$MNT/backups/kaeru-pass/snap-001.manifest.json"
chmod 0600 "$MNT/backups/kaeru-pass/snap-001.manifest.json"
if run_mounted backup-verify --app kaeru-pass --id snap-001; then
    fail backup_tamper_hmac "accepted"
elif grep -q 'hmac_mismatch' "$T/out"; then
    pass backup_tamper_hmac_fails
else
    fail backup_tamper_hmac_fails "$(cat "$T/out") $(cat "$T/err")"
fi
cp "$T/orig-snap-001.man" "$MNT/backups/kaeru-pass/snap-001.manifest.json"
chmod 0600 "$MNT/backups/kaeru-pass/snap-001.manifest.json"

# 6. Unsafe permissions refused (snapshot, manifest, key)
chmod 0644 "$MNT/backups/kaeru-pass/snap-001.bak"
if run_mounted backup-verify --app kaeru-pass --id snap-001; then
    fail backup_bad_bak_mode "accepted"
elif grep -q 'unsafe_snapshot_mode' "$T/out"; then
    pass backup_bad_bak_mode_fails
else
    fail backup_bad_bak_mode_fails "$(cat "$T/out")"
fi
chmod 0600 "$MNT/backups/kaeru-pass/snap-001.bak"

chmod 0644 "$MNT/backups/.backup.key"
if run_mounted backup-verify --app kaeru-pass --id snap-001; then
    fail backup_bad_key_mode "accepted"
elif grep -q 'unsafe_key_mode' "$T/out"; then
    pass backup_bad_key_mode_fails
else
    fail backup_bad_key_mode_fails "$(cat "$T/out")"
fi
chmod 0600 "$MNT/backups/.backup.key"

# 7. Missing key fail-closed
cp "$MNT/backups/.backup.key" "$T/orig-backup.key"
rm -f "$MNT/backups/.backup.key"
if run_mounted backup-verify --app kaeru-pass --id snap-001; then
    fail backup_missing_key "accepted"
elif grep -q 'missing_backup_key' "$T/out"; then
    pass backup_missing_key_fails
else
    fail backup_missing_key_fails "$(cat "$T/out")"
fi
cp "$T/orig-backup.key" "$MNT/backups/.backup.key"
chmod 0600 "$MNT/backups/.backup.key"

# 8. Traversal, disallowed apps, and symlinks refused
for badapp in ../evil kaeru-evil .hidden "bad app" ""; do
    if printf 'x' | run_mounted backup-put --app "$badapp" --id s1; then
        fail backup_refuses_bad_app "accepted '$badapp'"
    else
        pass backup_refuses_bad_app
    fi
done
for badid in ../evil a/b .hidden "s..1" "bad id" ""; do
    if printf 'x' | run_mounted backup-put --app vault --id "$badid"; then
        fail backup_refuses_bad_id "accepted '$badid'"
    else
        pass backup_refuses_bad_id
    fi
done
ln -s /etc/passwd "$T/sym-src"
if run_mounted backup-put --app vault --id symfile --file "$T/sym-src"; then
    fail backup_refuses_symlink_src "accepted"
else
    pass backup_refuses_symlink_src
fi
mkdir -p "$T/real-dir"
printf 'opaque' > "$T/real-dir/snap.enc"
ln -s "$T/real-dir" "$T/sym-dir"
if run_mounted backup-put --app vault --id symparent --file "$T/sym-dir/snap.enc"; then
    fail backup_refuses_symlink_parent "accepted"
else
    pass backup_refuses_symlink_parent
fi
mkdir -p "$MNT/backups/vault"
ln -s /etc/passwd "$MNT/backups/vault/sym.bak"
if run_mounted backup-verify --app vault --id sym; then
    fail backup_refuses_symlink_bak "accepted"
else
    pass backup_refuses_symlink_bak
fi
rm -f "$MNT/backups/vault/sym.bak"

# 9. Prune retention (4 snapshots, --keep 2 removes 2 oldest and keeps 2 newest)
for n in 1 2 3 4; do
    printf 'blob-%s' "$n" | run_mounted backup-put --app kaeru-osint --id "p-00$n" || fail backup_prune_setup "$(cat "$T/err")"
    # Assign distinct deterministic created_epoch values while keeping valid HMACs.
    KEY_HEX=$(cat "$MNT/backups/.backup.key")
    SHA=$(sha256sum "$MNT/backups/kaeru-osint/p-00$n.bak" | awk '{print $1}')
    BYTES=$(stat -c %s "$MNT/backups/kaeru-osint/p-00$n.bak")
    EP=$((1700000000 + n * 100))
    CAT="2026-12-30T00:0$n:00Z"
    MAC=$(printf '1|kaeru-osint|p-00%s|p-00%s.bak|android|%s|%s|%s|%s' "$n" "$n" "$CAT" "$EP" "$BYTES" "$SHA" \
        | python3 -I -c 'import hashlib,hmac,sys; k=sys.argv[1].encode(); print(hmac.new(k,sys.stdin.buffer.read(),hashlib.sha256).hexdigest())' "$KEY_HEX")
    printf '{"v":1,"app":"kaeru-osint","id":"p-00%s","file":"p-00%s.bak","origin":"android","created_at":"%s","created_epoch":%s,"bytes":%s,"sha256":"%s","hmac":"%s"}\n' \
        "$n" "$n" "$CAT" "$EP" "$BYTES" "$SHA" "$MAC" > "$MNT/backups/kaeru-osint/p-00$n.manifest.json"
    chmod 0600 "$MNT/backups/kaeru-osint/p-00$n.manifest.json"
done
if run_mounted backup-prune --app kaeru-osint --keep 0; then
    fail backup_prune_refuses_zero "accepted"
else
    pass backup_prune_refuses_zero
fi
if run_mounted backup-prune --app kaeru-osint --keep 2; then
    grep -q 'pruned=2 kept=2 app=kaeru-osint' "$T/out" \
        && [ ! -e "$MNT/backups/kaeru-osint/p-001.bak" ] \
        && [ ! -e "$MNT/backups/kaeru-osint/p-002.bak" ] \
        && [ -f "$MNT/backups/kaeru-osint/p-003.bak" ] \
        && [ -f "$MNT/backups/kaeru-osint/p-004.bak" ] \
        && pass backup_prune_retention || fail backup_prune_retention "$(cat "$T/out")"
else
    fail backup_prune_retention "$(cat "$T/err")"
fi
if run_mounted backup-verify --app kaeru-osint; then
    grep -q 'checked=2 ok=2 failed=0' "$T/out" && pass backup_prune_keeps_valid || fail backup_prune_keeps_valid "$(cat "$T/out")"
else
    fail backup_prune_keeps_valid "$(cat "$T/out") $(cat "$T/err")"
fi

# --- The same with only the tools the phone has: toybox and one-true-awk, no openssl or python3 ---
TOOLS="$(cd "$SRCDIR/../../../../prebuilts/build-tools/linux-x86/bin" 2>/dev/null && pwd)"
if [ -x "$TOOLS/toybox" ] && [ -x "$TOOLS/one-true-awk" ]; then
    P="$T/phone-bin"
    mkdir -p "$P"
    for _t in $("$TOOLS/toybox"); do ln -sf "$TOOLS/toybox" "$P/$_t"; done
    ln -sf "$TOOLS/one-true-awk" "$P/awk"
    ln -sf "$(command -v base64)" "$P/base64"   # on the phone, but not in this toybox
    printf '#!/bin/sh\necho 0\n' > "$P/id.new" && chmod 755 "$P/id.new" && mv -f "$P/id.new" "$P/id"
    # The script puts Android's folders first on its PATH; here they would be this computer's.
    cp -r "$T/hscripts" "$T/phone-scripts"
    sed -i 's|^PATH=.*|PATH="$PATH"|' "$T/phone-scripts/ryu-shared.sh"
    phone() {
        env PATH="$P" RYU_LINUX_DEV="$DEV" RYU_SHARED_MNT="$MNT" RYU_CRYPTSETUP="$CS" \
            /bin/sh "$T/phone-scripts/ryu-shared.sh" "$@" >"$T/out" 2>"$T/err"
    }
    rm -rf "$MNT/handoff" "$MNT/backups"
    if printf 'phone secret' | phone clip-put --slot ph --ttl 60; then pass phone_clip_put; else fail phone_clip_put "$(cat "$T/err")"; fi
    F="$MNT/handoff/clip-ph.json"
    f() { sed -nE "s/.*\"$1\":\"?([^\",}]*).*/\1/p" "$F"; }
    check phone_clip_hmac "$(f hmac)" "$(printf '1|android|snippet|0|%s|60|%s|%s' "$(f created_at)" "$(f nonce)" "$(f data_b64)" |
        python3 -I -c 'import hashlib,hmac,sys; print(hmac.new(open(sys.argv[1],"rb").read().strip(),sys.stdin.buffer.read(),hashlib.sha256).hexdigest())' "$MNT/handoff/.clip.key")"
    phone clip-get --slot ph --raw; check phone_clip_get "$(cat "$T/out")" "phone secret"
    if phone boot-intent-set linux dark pass && phone boot-intent-read; then pass phone_boot_intent; else fail phone_boot_intent "$(cat "$T/err")"; fi
    if phone boot-intent-set linux dark pass; then
        rm -f "$MNT/handoff/.intent.key"
        if phone boot-intent-read; then fail phone_boot_intent_without_key accepted; else pass phone_boot_intent_without_key; fi
    fi
    if printf 'blob' | phone backup-put --app vault --id p1 && phone backup-verify --app vault; then pass phone_backup; else fail phone_backup "$(cat "$T/out" "$T/err")"; fi
    if phone backup-prune --app vault --keep 1; then pass phone_backup_prune; else fail phone_backup_prune "$(cat "$T/err")"; fi
else
    echo "SKIP phone tools not found"
fi

exit $FAILED
