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
#   kaeru-vault shred-all
#   kaeru-vault --stdin create <name> <size_mb>   (passphrase: first line of stdin, for apps)
#   kaeru-vault --stdin open <name>

VAULT_DIR="/data/local/kaeru/vaults"
VAULT_EXT="luks"
MNT_BASE="/data/local/kaeru/mnt"
PATH="/system_ext/bin:/system/bin:/vendor/bin:${PATH:-/system/bin}"
export PATH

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
        # Android has no /run, so cryptsetup's lock directory /run/cryptsetup cannot exist.
        if [ -d /run/cryptsetup ]; then cryptsetup "$@"; else cryptsetup --disable-locks "$@"; fi
        return $?
    fi
    for base in /data/local/nhsystem/kali-arm64 /data/local/chroots/blackarch; do
        if [ -x "$base/usr/sbin/cryptsetup" ] || [ -x "$base/usr/bin/cryptsetup" ] || [ -x "$base/sbin/cryptsetup" ]; then
            cs="/usr/sbin/cryptsetup"
            [ -x "$base$cs" ] || cs="/usr/bin/cryptsetup"
            [ -x "$base$cs" ] || cs="/sbin/cryptsetup"
            mkdir -p "$base/dev" "$base/mnt/kaeru-vaults"
            # Remember a /dev bind this script made (a chroot session may already have its own),
            # so close_vault removes only ours.
            if ! is_mounted "$base/dev"; then
                mount -o bind /dev "$base/dev" || die "cannot bind /dev"
                : > "$VAULT_DIR/.devbind$(printf '%s' "$base" | tr / _)"
            fi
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
        echo "$VAULT_DIR/$name.$VAULT_EXT"
    else
        echo "/mnt/kaeru-vaults/$name.$VAULT_EXT"
    fi
}

list_vaults() {
    mkdir -p "$VAULT_DIR" "$MNT_BASE"
    chmod 700 "$VAULT_DIR" "$MNT_BASE"
    found=0
    for f in "$VAULT_DIR"/*."$VAULT_EXT"; do
        [ -f "$f" ] || continue
        found=1
        name=$(basename "$f" ".$VAULT_EXT")
        sz=$(du -h "$f" | awk '{print $1}')
        state="LOCKED"
        if is_mounted "$MNT_BASE/$name"; then
            state="OPEN ($MNT_BASE/$name)"
        elif [ -e "/dev/mapper/kaeru_vault_$name" ] || [ -e "/dev/block/mapper/kaeru_vault_$name" ]; then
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
    img="$VAULT_DIR/$name.$VAULT_EXT"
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
    open_mapper "$name" || {
        rm -f "$img"
        die "could not open newly created vault"
    }
    dev="/dev/mapper/$mapper"
    [ -e "$dev" ] || dev="/dev/block/mapper/$mapper"
    # ext4 volume labels are capped at 16 bytes ("vault_" + up to 10 chars).
    fs_label=$(printf 'vault_%s' "$name" | cut -c1-16)
    mke2fs -t ext4 -L "$fs_label" "$dev" || {
        run_cryptsetup close "$mapper" 2>/dev/null || true
        detach_vault_loops "$name"
        rm -f "$img"
        die "mke2fs failed on $dev"
    }
    run_cryptsetup close "$mapper" 2>/dev/null || true
    detach_vault_loops "$name"
    log "Vault '$name' created (${size_mb} MiB). Unlock with: kaeru-vault open $name"
}

open_vault() {
    name="$1"
    valid_name "$name" || die "invalid vault name '$name'"
    img="$VAULT_DIR/$name.$VAULT_EXT"
    [ -f "$img" ] || die "vault '$name' not found at $img"
    mnt="$MNT_BASE/$name"
    mapper="kaeru_vault_$name"

    if is_mounted "$mnt"; then
        log "Vault '$name' is already open at $mnt"
        return 0
    fi
    cs_img=$(vault_img_arg "$name")
    if [ ! -e "/dev/mapper/$mapper" ] && [ ! -e "/dev/block/mapper/$mapper" ]; then
        open_mapper "$name" || die "unlock failed for '$name'"
    fi
    dev="/dev/mapper/$mapper"
    [ -e "$dev" ] || dev="/dev/block/mapper/$mapper"
    mkdir -p "$mnt"
    chmod 700 "$mnt"
    mount -t ext4 -o noatime,nosuid,nodev "$dev" "$mnt" || {
        run_cryptsetup close "$mapper" 2>/dev/null || true
        detach_vault_loops "$name"
        die "mount failed on $dev"
    }
    log "Vault '$name' unlocked and mounted at $mnt"
}

# Detach every loop device backed by vault <name>'s image.
detach_vault_loops() {
    for bf in /sys/block/loop*/loop/backing_file; do
        [ -r "$bf" ] || continue
        case "$(cat "$bf" 2>/dev/null)" in
            "$VAULT_DIR/$1.$VAULT_EXT"|"/mnt/kaeru-vaults/$1.$VAULT_EXT")
                ldev="${bf#/sys/block/}"; ldev="${ldev%%/*}"
                losetup -d "/dev/block/$ldev" 2>/dev/null || losetup -d "/dev/$ldev" 2>/dev/null || true
                ;;
        esac
    done
}

# Unlock vault <name> as /dev/mapper/kaeru_vault_<name>. Native cryptsetup cannot attach a loop
# device on Android (it looks for /dev/loopN; the nodes are /dev/block/loopN), so attach one
# with losetup and open that; close_vault detaches it again.
open_mapper() {
    if command -v cryptsetup >/dev/null 2>&1; then
        ldev=$(losetup -sf "$VAULT_DIR/$1.$VAULT_EXT") || return 1
        run_cryptsetup_key open "$ldev" "kaeru_vault_$1" && return 0
        losetup -d "$ldev" 2>/dev/null || true
        return 1
    fi
    run_cryptsetup_key open "$(vault_img_arg "$1")" "kaeru_vault_$1"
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
    # Detach the backing loop device (attached by open_mapper, or left behind by dmctl delete).
    detach_vault_loops "$name"
    # Clean up chroot bind mount only when no other kaeru_vault_* devices remain open.
    any_open=0
    for m in /dev/mapper/kaeru_vault_* /dev/block/mapper/kaeru_vault_*; do
        [ -e "$m" ] && { any_open=1; break; }
    done
    if [ "$any_open" = 0 ]; then
        for base in /data/local/nhsystem/kali-arm64 /data/local/chroots/blackarch; do
            is_mounted "$base/mnt/kaeru-vaults" && umount "$base/mnt/kaeru-vaults" 2>/dev/null || true
            mark="$VAULT_DIR/.devbind$(printf '%s' "$base" | tr / _)"
            if [ -f "$mark" ]; then
                { ! is_mounted "$base/dev" || umount "$base/dev" 2>/dev/null || umount -l "$base/dev" 2>/dev/null; } \
                    && rm -f "$mark"
            fi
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
    img="$VAULT_DIR/$name.$VAULT_EXT"
    [ -f "$img" ] || die "vault '$name' not found"
    close_vault "$name"
    # Best-effort cryptographic erasure: overwrite first 16 MiB (LUKS2 header + keyslots),
    # flush before unlink, remove the container, and trigger fstrim. Note: F2FS/UFS
    # wear-leveling writes out of place, so key-material erasure relies on Android's FBE +
    # UFS TRIM/GC in addition to this overwrite.
    dd if=/dev/urandom of="$img" bs=1048576 count=16 conv=notrunc 2>/dev/null || \
        die "failed to overwrite LUKS header for '$name' ($img)"
    sync
    rm -f "$img" || die "overwrote LUKS header for '$name' but failed to delete $img"
    rmdir "$MNT_BASE/$name" 2>/dev/null || true
    sm fstrim >/dev/null 2>&1 || true
    log "Vault '$name' LUKS header overwritten, container deleted, and TRIM requested."
}

shred_all() {
    close_all
    if [ ! -d "$VAULT_DIR" ]; then
        log "No vault directory at $VAULT_DIR; nothing to shred."
        return 0
    fi
    shredded=0
    failed=0
    for img in "$VAULT_DIR"/*."$VAULT_EXT"; do
        [ -f "$img" ] || continue
        name=$(basename "$img" ".$VAULT_EXT")
        if dd if=/dev/urandom of="$img" bs=1048576 count=16 conv=notrunc 2>/dev/null; then
            sync
            if rm -f "$img" 2>/dev/null; then
                rmdir "$MNT_BASE/$name" 2>/dev/null || true
                shredded=$((shredded + 1))
            else
                log "ERROR: overwrote LUKS header for '$name' but failed to delete $img."
                shredded=$((shredded + 1))
                failed=$((failed + 1))
            fi
        else
            log "ERROR: failed to overwrite LUKS header for '$name' ($img)."
            failed=$((failed + 1))
        fi
    done
    if [ "$shredded" -gt 0 ]; then
        sm fstrim >/dev/null 2>&1 || true
        log "Shredded $shredded LUKS2 vault header(s), deleted container(s), and requested TRIM."
    elif [ "$failed" -eq 0 ]; then
        log "No vaults found in $VAULT_DIR to shred."
    fi
    [ "$failed" -eq 0 ]
}

# Validate a vault-relative path (no leading '/', no '..' component, no control chars).
vault_resolve_path() {
    vname="$1"; rel="${2:-}"
    valid_name "$vname" || die "invalid vault name '$vname'"
    mnt="$MNT_BASE/$vname"
    is_mounted "$mnt" || die "vault '$vname' is not open"
    case "$rel" in
        /*|*../*|*/..|..|*"	"*|*"
"*)
            die "invalid vault path '$rel'"
            ;;
    esac
    if [ -z "$rel" ] || [ "$rel" = "." ]; then
        printf '%s' "$mnt"
        return 0
    fi
    # The leaf may be a symlink (ls/rm act on the link itself), but every directory on the way
    # must stay inside the vault: a symlinked parent would point root at files outside it.
    path="$mnt/${rel%/}"
    parent=$(readlink -f -- "${path%/*}" 2>/dev/null) || die "invalid vault path '$rel'"
    case "$parent" in
        "$mnt"|"$mnt"/*) ;;
        *) die "vault path '$rel' leaves the vault" ;;
    esac
    printf '%s' "$path"
}

vault_ls() {
    vname="$1"; rel="${2:-}"
    dir=$(vault_resolve_path "$vname" "$rel") || exit 1
    [ -d "$dir" ] && [ ! -L "$dir" ] || die "not a directory: $rel"
    for item in "$dir"/* "$dir"/.*; do
        [ -e "$item" ] || [ -L "$item" ] || continue
        base=$(basename "$item")
        [ "$base" = "." ] || [ "$base" = ".." ] || [ "$base" = "lost+found" ] && continue
        if [ -d "$item" ]; then
            t="D"
            sz="0"
        else
            t="F"
            sz=$(stat -c '%s' "$item" 2>/dev/null || wc -c < "$item" 2>/dev/null || echo 0)
        fi
        mt=$(stat -c '%Y' "$item" 2>/dev/null || echo 0)
        printf '%s\t%s\t%s\t%s\n' "$t" "$sz" "$mt" "$base"
    done
}

vault_mkdir() {
    vname="$1"; rel="$2"
    [ -n "$rel" ] || die "missing folder path"
    target=$(vault_resolve_path "$vname" "$rel") || exit 1
    mkdir -p "$target" || die "mkdir failed"
    chmod 700 "$target" 2>/dev/null || true
    log "Created folder '$rel' in vault '$vname'."
}

vault_import() {
    vname="$1"; src="$2"; rel_dir="${3:-}"
    [ -e "$src" ] || die "source not found: $src"
    dest_dir=$(vault_resolve_path "$vname" "$rel_dir") || exit 1
    [ -d "$dest_dir" ] && [ ! -L "$dest_dir" ] || die "destination folder not found in vault: $rel_dir"
    base=$(basename "$src")
    dest="$dest_dir/$base"
    # cp onto an existing symlink would write through it, possibly outside the vault.
    [ ! -e "$dest" ] && [ ! -L "$dest" ] || die "'$base' already exists in the vault"
    cp -a "$src" "$dest" || die "import failed"
    chmod -R go-rwx "$dest" 2>/dev/null || true
    sync
    log "Imported '$base' into vault '$vname'."
}

vault_export() {
    vname="$1"; rel="$2"; dest_dir="$3"
    [ -n "$rel" ] || die "missing vault path"
    [ -d "$dest_dir" ] || mkdir -p "$dest_dir" || die "cannot create destination: $dest_dir"
    src=$(vault_resolve_path "$vname" "$rel") || exit 1
    [ -e "$src" ] || die "vault item not found: $rel"
    base=$(basename "$src")
    dest="$dest_dir/$base"
    cp -a "$src" "$dest" || die "export failed"
    # Match Android shared storage ownership/perms so KaeruFiles and user apps can read it.
    if chown -R media_rw:media_rw "$dest" 2>/dev/null; then
        :
    else
        chown -R 1023:1023 "$dest" 2>/dev/null || true
    fi
    if [ -d "$dest" ]; then
        find "$dest" -type d -exec chmod 770 {} + 2>/dev/null || true
        find "$dest" -type f -exec chmod 660 {} + 2>/dev/null || true
    else
        chmod 660 "$dest" 2>/dev/null || true
    fi
    sync
    log "Exported '$base' to $dest"
}

vault_rm() {
    vname="$1"; rel="$2"
    [ -n "$rel" ] || die "missing vault path"
    target=$(vault_resolve_path "$vname" "$rel") || exit 1
    [ -e "$target" ] || [ -L "$target" ] || die "vault item not found: $rel"
    [ "$target" != "$MNT_BASE/$vname" ] || die "refusing to delete vault root"
    # Overwrite only a regular file in the vault: dd follows symlinks, and a link's target may
    # be outside the vault.
    if [ -f "$target" ] && [ ! -L "$target" ]; then
        sz=$(stat -c '%s' "$target" 2>/dev/null || echo 0)
        if [ "$sz" -gt 0 ] && [ "$sz" -le 67108864 ]; then
            dd if=/dev/urandom of="$target" bs=65536 count=$(( (sz + 65535) / 65536 )) conv=notrunc 2>/dev/null || true
            sync
        fi
    fi
    rm -rf "$target" || die "remove failed"
    sync
    log "Removed '$rel' from vault '$vname'."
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
    list|status)        list_vaults ;;
    create)             create_vault "$@" ;;
    open|mount)         open_vault "$@" ;;
    close|lock)         close_vault "$@" ;;
    close-all)          close_all ;;
    shred|wipe)         shred_vault "$@" ;;
    shred-all|wipe-all) shred_all ;;
    ls)                 vault_ls "$@" ;;
    mkdir)              vault_mkdir "$@" ;;
    import)             vault_import "$@" ;;
    export)             vault_export "$@" ;;
    rm)                 vault_rm "$@" ;;
    *)                  die "usage: kaeru-vault <list|create <name> <mb>|open <name>|close <name>|close-all|shred <name>|shred-all|ls|mkdir|import|export|rm>" ;;
esac
