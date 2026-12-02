#!/system/bin/sh
# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: GPL-3.0-only
# Ryū KaeruOS encrypted container manager (/system_ext/bin/kaeru-vault).
#
# Creates and manages LUKS2 / dm-crypt encrypted ext4 vaults under /data/local/kaeru/vaults/
# independent of Android's FBE unlock. Requires kernel CONFIG_DM_CRYPT=y (enabled on FroggerPro)
# and cryptsetup in Kali or BlackArch chroot (or /system_ext/bin).
#
# Usage (as root):
#   kaeru-vault list
#   kaeru-vault create <name> <size_mb>
#   kaeru-vault open <name>
#   kaeru-vault close <name>
#   kaeru-vault close-all
#   kaeru-vault shred <name>
#   kaeru-vault --stdin create <name> <size_mb>   (passphrase: first line of stdin, for apps)
#   kaeru-vault --stdin open <name>

VAULT_DIR="/data/local/kaeru/vaults"
MNT_BASE="/data/local/kaeru/mnt"

log() { echo "[kaeru-vault] $*"; }
die() { echo "[kaeru-vault] ERROR: $*" >&2; exit 1; }

require_root() {
    [ "$(id -u)" = 0 ] || die "run as root (su -c kaeru-vault ...)"
}

ensure_global_ns() {
    [ -n "$KAERU_VAULT_NS" ] && return 0
    if [ "$(readlink /proc/self/ns/mnt 2>/dev/null)" != "$(readlink /proc/1/ns/mnt 2>/dev/null)" ]; then
        if command -v nsenter >/dev/null 2>&1; then
            KAERU_VAULT_NS=1 exec nsenter -t 1 -m -- /system/bin/sh "$0" "$@"
        fi
    fi
    KAERU_VAULT_NS=1
    export KAERU_VAULT_NS
}

valid_name() {
    case "$1" in
        ""|*[!A-Za-z0-9_-]*) return 1 ;;
        *) return 0 ;;
    esac
}

is_mounted() {
    awk -v m="$1" '$2 == m { found = 1 } END { exit !found }' /proc/mounts
}

# Run cryptsetup natively if present, else inside a mounted chroot (binds /dev + /data/local/kaeru).
run_cryptsetup() {
    if command -v cryptsetup >/dev/null 2>&1; then
        cryptsetup "$@"
        return $?
    fi
    for base in /data/local/nhsystem/kali-arm64 /data/local/chroots/blackarch; do
        if [ -x "$base/usr/sbin/cryptsetup" ] || [ -x "$base/sbin/cryptsetup" ]; then
            cs="/usr/sbin/cryptsetup"
            [ -x "$base$cs" ] || cs="/sbin/cryptsetup"
            mkdir -p "$base/mnt/kaeru-vaults"
            is_mounted "$base/mnt/kaeru-vaults" || mount -o bind "$VAULT_DIR" "$base/mnt/kaeru-vaults" || die "cannot bind $VAULT_DIR"
            # Translate host $VAULT_DIR paths to /mnt/kaeru-vaults inside chroot.
            chroot "$base" "$cs" "$@"
            rc=$?
            return "$rc"
        fi
    done
    die "cryptsetup not found. Install cryptsetup in Kali (apt install cryptsetup) or BlackArch (pacman -S cryptsetup)."
}

# Translate a vault file path depending on whether native or chroot cryptsetup is used.
vault_img_arg() {
    name="$1"
    if command -v cryptsetup >/dev/null 2>&1; then
        echo "$VAULT_DIR/$name.luks"
    else
        echo "/mnt/kaeru-vaults/$name.luks"
    fi
}

list_vaults() {
    mkdir -p "$VAULT_DIR" "$MNT_BASE"
    chmod 700 "$VAULT_DIR" "$MNT_BASE"
    found=0
    for f in "$VAULT_DIR"/*.luks; do
        [ -f "$f" ] || continue
        found=1
        name=$(basename "$f" .luks)
        sz=$(du -h "$f" | awk '{print $1}')
        state="LOCKED"
        if is_mounted "$MNT_BASE/$name"; then
            state="OPEN ($MNT_BASE/$name)"
        elif [ -e "/dev/mapper/kaeru_vault_$name" ]; then
            state="MAPPED (unmounted)"
        fi
        printf "%-20s %8s  %s\n" "$name" "$sz" "$state"
    done
    [ "$found" = 1 ] || echo "No encrypted vaults in $VAULT_DIR."
}

# With --stdin the passphrase was read once into VAULT_PASS (never exported, never on a command
# line) and goes to cryptsetup as --key-file=- (exact bytes, no newline, matching what an
# interactive prompt produces). Without it cryptsetup prompts on the terminal as before.
run_cryptsetup_key() {
    if [ "$PASS_STDIN" = 1 ]; then
        printf '%s' "$VAULT_PASS" | run_cryptsetup --key-file=- "$@"
    else
        run_cryptsetup "$@"
    fi
}

create_vault() {
    name="$1"; size_mb="${2:-512}"
    valid_name "$name" || die "invalid vault name '$name' (use letters, digits, - or _)"
    case "$size_mb" in
        ""|*[!0-9]*) die "size_mb must be an integer (e.g. 512)" ;;
    esac
    [ "$size_mb" -ge 32 ] || die "minimum vault size is 32 MiB"

    mkdir -p "$VAULT_DIR" "$MNT_BASE"
    chmod 700 "$VAULT_DIR" "$MNT_BASE"
    img="$VAULT_DIR/$name.luks"
    [ ! -e "$img" ] || die "vault '$name' already exists at $img"

    log "Allocating ${size_mb} MiB encrypted container at $img..."
    truncate -s "${size_mb}M" "$img" || die "truncate failed"
    chmod 600 "$img"

    # Set SELinux label so the kernel loop/dm-crypt driver can read/write it cleanly.
    if grep -qs 'frogger_chroot_image_file' /system_ext/etc/selinux/system_ext_sepolicy.cil 2>/dev/null; then
        chcon u:object_r:frogger_chroot_image_file:s0 "$img" 2>/dev/null || true
    else
        chcon u:object_r:vold_data_file:s0 "$img" 2>/dev/null || true
    fi

    cs_img=$(vault_img_arg "$name")
    log "Formatting LUKS2 header (AES-XTS-Plain64, 512-bit key, Argon2id KDF)..."
    batch=""
    [ "$PASS_STDIN" = 1 ] && batch="--batch-mode"
    if ! run_cryptsetup_key luksFormat $batch --type luks2 --cipher aes-xts-plain64 --key-size 512 --hash sha256 \
            --pbkdf argon2id --pbkdf-memory 262144 --pbkdf-parallel 4 "$cs_img"; then
        log "WARN: Argon2id luksFormat failed; falling back to PBKDF2-SHA256."
        run_cryptsetup_key luksFormat $batch --type luks2 --cipher aes-xts-plain64 --key-size 512 --hash sha256 --pbkdf pbkdf2 "$cs_img" || {
            rm -f "$img"
            die "luksFormat failed"
        }
    fi

    mapper="kaeru_vault_$name"
    log "Opening vault to create ext4 filesystem..."
    run_cryptsetup_key open "$cs_img" "$mapper" || die "could not open newly created vault"
    dev="/dev/mapper/$mapper"
    [ -e "$dev" ] || dev="/dev/block/mapper/$mapper"
    mke2fs -t ext4 -L "vault_$name" "$dev" || {
        run_cryptsetup close "$mapper" 2>/dev/null || true
        die "mke2fs failed on $dev"
    }
    run_cryptsetup close "$mapper" 2>/dev/null || true
    log "Vault '$name' created (${size_mb} MiB). Unlock with: kaeru-vault open $name"
}

open_vault() {
    name="$1"
    valid_name "$name" || die "invalid vault name '$name'"
    img="$VAULT_DIR/$name.luks"
    [ -f "$img" ] || die "vault '$name' not found at $img"
    mnt="$MNT_BASE/$name"
    mapper="kaeru_vault_$name"

    if is_mounted "$mnt"; then
        log "Vault '$name' is already open at $mnt"
        return 0
    fi
    cs_img=$(vault_img_arg "$name")
    if [ ! -e "/dev/mapper/$mapper" ] && [ ! -e "/dev/block/mapper/$mapper" ]; then
        run_cryptsetup_key open "$cs_img" "$mapper" || die "unlock failed for '$name'"
    fi
    dev="/dev/mapper/$mapper"
    [ -e "$dev" ] || dev="/dev/block/mapper/$mapper"
    mkdir -p "$mnt"
    chmod 700 "$mnt"
    mount -t ext4 -o noatime,nosuid,nodev "$dev" "$mnt" || {
        run_cryptsetup close "$mapper" 2>/dev/null || true
        die "mount failed on $dev"
    }
    log "Vault '$name' unlocked and mounted at $mnt"
}

close_vault() {
    name="$1"
    valid_name "$name" || die "invalid vault name '$name'"
    mnt="$MNT_BASE/$name"
    mapper="kaeru_vault_$name"

    if is_mounted "$mnt"; then
        sync
        umount "$mnt" 2>/dev/null || umount -l "$mnt" 2>/dev/null || true
    fi
    if [ -e "/dev/mapper/$mapper" ] || [ -e "/dev/block/mapper/$mapper" ]; then
        if ! run_cryptsetup close "$mapper" 2>/dev/null; then
            dmctl delete "$mapper" 2>/dev/null || true
            # Detach any backing loop device left behind by dmctl delete.
            for bf in /sys/block/loop*/loop/backing_file; do
                [ -r "$bf" ] || continue
                case "$(cat "$bf" 2>/dev/null)" in
                    "$VAULT_DIR/$name.luks"|"/mnt/kaeru-vaults/$name.luks")
                        ldev="${bf#/sys/block/}"; ldev="${ldev%%/*}"
                        losetup -d "/dev/block/$ldev" 2>/dev/null || losetup -d "/dev/$ldev" 2>/dev/null || true
                        ;;
                esac
            done
        fi
    fi
    # Clean up chroot bind mount only when no other kaeru_vault_* devices remain open.
    any_open=0
    for m in /dev/mapper/kaeru_vault_* /dev/block/mapper/kaeru_vault_*; do
        [ -e "$m" ] && { any_open=1; break; }
    done
    if [ "$any_open" = 0 ]; then
        for base in /data/local/nhsystem/kali-arm64 /data/local/chroots/blackarch; do
            is_mounted "$base/mnt/kaeru-vaults" && umount "$base/mnt/kaeru-vaults" 2>/dev/null || true
        done
    fi
    log "Vault '$name' locked."
}

close_all() {
    for d in "$MNT_BASE"/*; do
        [ -d "$d" ] || continue
        n=$(basename "$d")
        is_mounted "$d" && close_vault "$n"
    done
    for m in /dev/mapper/kaeru_vault_* /dev/block/mapper/kaeru_vault_*; do
        [ -e "$m" ] || continue
        n=$(basename "$m")
        n=${n#kaeru_vault_}
        close_vault "$n"
    done
}

shred_vault() {
    name="$1"
    valid_name "$name" || die "invalid vault name '$name'"
    img="$VAULT_DIR/$name.luks"
    [ -f "$img" ] || die "vault '$name' not found"
    close_vault "$name"
    # Best-effort cryptographic erasure: overwrite first 16 MiB (LUKS2 header + keyslots),
    # remove the container, and trigger fstrim. Note: F2FS/UFS wear-leveling writes out of place,
    # so key-material erasure relies on Android's FBE + UFS TRIM/GC in addition to this overwrite.
    dd if=/dev/urandom of="$img" bs=1M count=16 conv=notrunc 2>/dev/null || true
    sync
    rm -f "$img"
    rmdir "$MNT_BASE/$name" 2>/dev/null || true
    sm fstrim >/dev/null 2>&1 || true
    log "Vault '$name' LUKS header overwritten, container deleted, and TRIM requested."
}

require_root
ensure_global_ns "$@"

PASS_STDIN=0
if [ "$1" = "--stdin" ]; then
    PASS_STDIN=1
    shift
fi
cmd="${1:-list}"
shift || true
if [ "$PASS_STDIN" = 1 ]; then
    IFS= read -r VAULT_PASS || true
    [ -n "$VAULT_PASS" ] || die "--stdin given but no passphrase on stdin"
    if [ "$cmd" = create ] && [ "${#VAULT_PASS}" -lt 8 ]; then
        die "use a passphrase of at least 8 characters"
    fi
fi
case "$cmd" in
    list|status) list_vaults ;;
    create)      create_vault "$@" ;;
    open|mount)  open_vault "$@" ;;
    close|lock)  close_vault "$@" ;;
    close-all)   close_all ;;
    shred|wipe)  shred_vault "$@" ;;
    *)           die "usage: kaeru-vault <list|create <name> <mb>|open <name>|close <name>|close-all|shred <name>>" ;;
esac
