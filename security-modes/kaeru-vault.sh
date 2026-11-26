#!/system/bin/sh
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
    log "Formatting LUKS2 header (AES-XTS-Plain64, 512-bit key)..."
    run_cryptsetup luksFormat --type luks2 --cipher aes-xts-plain64 --key-size 512 --hash sha256 --pbkdf pbkdf2 "$cs_img" || {
        rm -f "$img"
        die "luksFormat failed"
    }

    mapper="kaeru_vault_$name"
    log "Opening vault to create ext4 filesystem..."
    run_cryptsetup open "$cs_img" "$mapper" || die "could not open newly created vault"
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
        run_cryptsetup open "$cs_img" "$mapper" || die "unlock failed for '$name'"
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
        run_cryptsetup close "$mapper" 2>/dev/null || dmctl delete "$mapper" 2>/dev/null || true
    fi
    # Clean up chroot bind mount if idle.
    for base in /data/local/nhsystem/kali-arm64 /data/local/chroots/blackarch; do
        is_mounted "$base/mnt/kaeru-vaults" && umount "$base/mnt/kaeru-vaults" 2>/dev/null || true
    done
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
    # Cryptographic erasure: overwrite first 16 MiB (LUKS2 header + keyslots) with random bytes, then remove.
    dd if=/dev/urandom of="$img" bs=1M count=16 conv=notrunc 2>/dev/null || true
    sync
    rm -f "$img"
    rmdir "$MNT_BASE/$name" 2>/dev/null || true
    log "Vault '$name' LUKS header overwritten and container deleted."
}

require_root
ensure_global_ns "$@"

cmd="${1:-list}"
shift || true
case "$cmd" in
    list|status) list_vaults ;;
    create)      create_vault "$@" ;;
    open|mount)  open_vault "$@" ;;
    close|lock)  close_vault "$@" ;;
    close-all)   close_all ;;
    shred|wipe)  shred_vault "$@" ;;
    *)           die "usage: kaeru-vault <list|create <name> <mb>|open <name>|close <name>|close-all|shred <name>>" ;;
esac
