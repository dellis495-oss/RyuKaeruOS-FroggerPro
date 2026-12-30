#!/system/bin/sh
# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: GPL-3.0-only
# Ryū KaeruOS fail-closed covert duress / panic handler (/system_ext/bin/kaeru-panic).
#
# Non-destructive session panic response invoked silently on duress vault unlock or
# manual panic trigger:
#   1. Clears ephemeral caches (zero-overwriting regular files before unlink).
#   2. Clears ephemeral clipboard bridge files and Android primary clipboard.
#   3. Clears the ryu_shared handoff queue.
#   4. Locks open vaults / ryu_shared / dm-crypt mappers safely.
#   5. Emits a covert Glyph Matrix pulse cue if kaeru-glyph is available.
#
# Supports --root <dir> (host testing), --dry-run, --status, --covert/--quiet.
# Never logs secret contents, never follows symlinks, never modifies kaeru-burn-wipe.sh.

set -u

MODE="trigger"
DRY_RUN=0
COVERT=0
ROOT="/"
GLYPH_CUE="duress_covert"
ROOT_EXPLICIT=0

log() {
    [ "$COVERT" = 1 ] && return 0
    printf '[kaeru-panic] %s\n' "$*"
}

die() {
    if [ "$COVERT" = 1 ]; then
        exit 1
    fi
    printf '[kaeru-panic] ERROR: %s\n' "$*" >&2
    exit 1
}

usage() {
    cat <<'EOF'
usage: kaeru-panic [--trigger|--status] [--dry-run] [--covert|--quiet] [--root <dir>] [--glyph-cue <cue>]
EOF
}

while [ $# -gt 0 ]; do
    case "$1" in
        --trigger)
            MODE="trigger"
            ;;
        --status)
            MODE="status"
            ;;
        --dry-run)
            DRY_RUN=1
            ;;
        --covert|--quiet)
            COVERT=1
            ;;
        --root)
            [ $# -ge 2 ] || die "--root requires a directory argument"
            shift
            ROOT="$1"
            ROOT_EXPLICIT=1
            ;;
        --root=*)
            ROOT="${1#--root=}"
            ROOT_EXPLICIT=1
            ;;
        --glyph-cue)
            [ $# -ge 2 ] || die "--glyph-cue requires a cue name"
            shift
            GLYPH_CUE="$1"
            ;;
        --glyph-cue=*)
            GLYPH_CUE="${1#--glyph-cue=}"
            ;;
        -h|--help)
            usage
            exit 0
            ;;
        *)
            die "unknown option '$1'"
            ;;
    esac
    shift
done

# Validate glyph cue strictly (allowlist characters only).
case "$GLYPH_CUE" in
    ''|*[!a-zA-Z0-9_-]*)
        die "invalid glyph cue name"
        ;;
esac

# Validate root directory fail-closed: reject empty, symlinks, or non-directories.
[ -n "$ROOT" ] || die "root directory must not be empty"
case "$ROOT" in
    *..*)
        die "refusing path traversal in --root"
        ;;
esac
[ ! -L "$ROOT" ] || die "refusing symlink root directory"
[ -d "$ROOT" ] || die "root directory does not exist"

# Normalize trailing slash (keep "/" as "").
ROOT_PHYS=$(cd "$ROOT" 2>/dev/null && pwd -P) || die "cannot resolve root directory"
if [ "$ROOT_PHYS" = "/" ]; then
    PREFIX=""
else
    PREFIX="$ROOT_PHYS"
fi

# Resolve optional external tool binaries cleanly.
# When --root is explicitly set for host testing, only invoke tools provided via env overrides
# so host tests never accidentally touch real system vaults or hardware.
resolve_bin() {
    env_val="$1"
    default_name="$2"
    if [ -n "$env_val" ]; then
        if [ ! -L "$env_val" ] && [ -x "$env_val" ]; then
            printf '%s' "$env_val"
            return 0
        fi
        return 1
    fi
    if [ "$ROOT_EXPLICIT" = 1 ]; then
        return 1
    fi
    command -v "$default_name" 2>/dev/null
}

VAULT_BIN=$(resolve_bin "${KAERU_VAULT_BIN:-}" "kaeru-vault" || true)
SHARED_BIN=$(resolve_bin "${KAERU_RYU_SHARED_BIN:-}" "ryu-shared.sh" || true)
GLYPH_BIN=$(resolve_bin "${KAERU_GLYPH_BIN:-}" "kaeru-glyph" || true)
CMD_BIN=$(resolve_bin "${KAERU_CMD_BIN:-}" "cmd" || true)
CRYPT_BIN=$(resolve_bin "${KAERU_CRYPTSETUP_BIN:-}" "cryptsetup" || true)

CACHE_DIRS="
$PREFIX/data/local/kaeru/cache
$PREFIX/data/local/tmp/kaeru-cache
$PREFIX/tmp/kaeru-ephemeral
"
CLIP_DIRS="
$PREFIX/data/local/ryu-shared/clip
$PREFIX/mnt/ryu-shared/clip
$PREFIX/data/local/kaeru/clip
"
HANDOFF_DIRS="
$PREFIX/data/local/ryu-shared/handoff
$PREFIX/mnt/ryu-shared/handoff
"

# Verify a path is strictly beneath ROOT_PHYS and contains no symlink ancestor below ROOT_PHYS.
path_safe_under_root() {
    target="$1"
    case "$target" in
        "$PREFIX"/*) ;;
        *) return 1 ;;
    esac
    [ ! -L "$target" ] || return 1
    # Walk parent components up to PREFIX rejecting symlinks.
    cur="$target"
    while [ "$cur" != "$PREFIX" ] && [ "$cur" != "/" ] && [ -n "$cur" ]; do
        [ ! -L "$cur" ] || return 1
        next=$(dirname "$cur")
        [ "$next" = "$cur" ] && break
        cur="$next"
    done
    return 0
}

# Zero-overwrite a regular file (up to 4 MiB) before unlinking it.
shred_regular_file() {
    f="$1"
    [ -f "$f" ] || return 0
    [ ! -L "$f" ] || return 1
    sz=$(wc -c < "$f" 2>/dev/null || echo 0)
    sz=$(printf '%s' "$sz" | tr -d ' \t\r\n')
    case "$sz" in
        ''|*[!0-9]*) sz=0 ;;
    esac
    if [ "$sz" -gt 0 ] && [ "$sz" -le 4194304 ]; then
        dd if=/dev/zero of="$f" bs=1 count="$sz" conv=notrunc >/dev/null 2>&1 || true
    elif [ "$sz" -gt 4194304 ]; then
        dd if=/dev/zero of="$f" bs=65536 count=64 conv=notrunc >/dev/null 2>&1 || true
    fi
    rm -f -- "$f" 2>/dev/null || return 1
    return 0
}

count_entries_in_dirs() {
    dir_list="$1"
    total=0
    for d in $dir_list; do
        [ -n "$d" ] || continue
        if ! path_safe_under_root "$d"; then
            continue
        fi
        [ -d "$d" ] || continue
        for entry in "$d"/* "$d"/.[!.]* "$d"/..?*; do
            [ -e "$entry" ] || [ -L "$entry" ] || continue
            [ ! -L "$entry" ] || continue
            total=$((total + 1))
        done
    done
    printf '%s' "$total"
}

skipped_symlinks=0
cleared_count=0

clear_dir_contents() {
    dir_list="$1"
    label="$2"
    for d in $dir_list; do
        [ -n "$d" ] || continue
        if [ -L "$d" ]; then
            skipped_symlinks=$((skipped_symlinks + 1))
            log "skipped symlink dir ($label)"
            continue
        fi
        if ! path_safe_under_root "$d"; then
            skipped_symlinks=$((skipped_symlinks + 1))
            log "skipped unsafe dir ($label)"
            continue
        fi
        [ -d "$d" ] || continue
        for entry in "$d"/* "$d"/.[!.]* "$d"/..?*; do
            [ -e "$entry" ] || [ -L "$entry" ] || continue
            if [ -L "$entry" ]; then
                skipped_symlinks=$((skipped_symlinks + 1))
                log "skipped symlink entry ($label)"
                continue
            fi
            if [ "$DRY_RUN" = 1 ]; then
                cleared_count=$((cleared_count + 1))
                continue
            fi
            if [ -d "$entry" ]; then
                # Remove subdirectories only if they contain no symlinks; fail closed on symlinks inside.
                if find "$entry" -type l 2>/dev/null | grep -q .; then
                    skipped_symlinks=$((skipped_symlinks + 1))
                    log "skipped dir containing symlink ($label)"
                    continue
                fi
                rm -rf -- "$entry" 2>/dev/null && cleared_count=$((cleared_count + 1))
            elif [ -f "$entry" ]; then
                if shred_regular_file "$entry"; then
                    cleared_count=$((cleared_count + 1))
                fi
            fi
        done
    done
}

# Status mode: read-only readiness inspection (zero secrets).
if [ "$MODE" = "status" ]; then
    cache_n=$(count_entries_in_dirs "$CACHE_DIRS")
    clip_n=$(count_entries_in_dirs "$CLIP_DIRS")
    handoff_n=$(count_entries_in_dirs "$HANDOFF_DIRS")
    printf 'panic_ready=1\n'
    printf 'dry_run=%s\n' "$DRY_RUN"
    printf 'ephemeral_items=%s\n' "$cache_n"
    printf 'clip_items=%s\n' "$clip_n"
    printf 'handoff_items=%s\n' "$handoff_n"
    printf 'vault_bin_present=%s\n' "$([ -n "$VAULT_BIN" ] && echo 1 || echo 0)"
    printf 'ryu_shared_bin_present=%s\n' "$([ -n "$SHARED_BIN" ] && echo 1 || echo 0)"
    printf 'glyph_bin_present=%s\n' "$([ -n "$GLYPH_BIN" ] && echo 1 || echo 0)"
    exit 0
fi

# Trigger mode (or dry-run simulation).
errors=0

cache_before=$(count_entries_in_dirs "$CACHE_DIRS")
clear_dir_contents "$CACHE_DIRS" "cache"
log "cache_items=$cache_before"

clip_before=$(count_entries_in_dirs "$CLIP_DIRS")
clear_dir_contents "$CLIP_DIRS" "clip"
if [ "$DRY_RUN" = 0 ] && [ -n "$CMD_BIN" ]; then
    "$CMD_BIN" clipboard clear >/dev/null 2>&1 || true
fi
log "clip_items=$clip_before"

handoff_before=$(count_entries_in_dirs "$HANDOFF_DIRS")
clear_dir_contents "$HANDOFF_DIRS" "handoff"
log "handoff_items=$handoff_before"

# Lock open vaults and ryu_shared safely.
vault_locked=0
if [ -n "$VAULT_BIN" ]; then
    if [ "$DRY_RUN" = 1 ]; then
        log "would_lock_vault=1"
    else
        if "$VAULT_BIN" lock >/dev/null 2>&1; then
            vault_locked=1
        else
            errors=$((errors + 1))
        fi
    fi
fi

shared_locked=0
if [ -n "$SHARED_BIN" ]; then
    if [ "$DRY_RUN" = 1 ]; then
        log "would_lock_ryu_shared=1"
    else
        if "$SHARED_BIN" lock >/dev/null 2>&1; then
            shared_locked=1
        else
            errors=$((errors + 1))
        fi
    fi
fi

# Close any active kaeru_* dm-crypt mappers if cryptsetup hook is present.
mappers_closed=0
if [ -n "$CRYPT_BIN" ] && [ -d "$PREFIX/dev/mapper" ] && path_safe_under_root "$PREFIX/dev/mapper"; then
    for mapper in "$PREFIX/dev/mapper"/kaeru_*; do
        [ -e "$mapper" ] || continue
        [ ! -L "$mapper" ] || { skipped_symlinks=$((skipped_symlinks + 1)); continue; }
        mname=$(basename "$mapper")
        if [ "$DRY_RUN" = 1 ]; then
            log "would_close_mapper=$mname"
        else
            if "$CRYPT_BIN" close "$mname" >/dev/null 2>&1; then
                mappers_closed=$((mappers_closed + 1))
            else
                errors=$((errors + 1))
            fi
        fi
    done
fi

# Emit covert Glyph pulse trigger if present.
glyph_triggered=0
if [ -n "$GLYPH_BIN" ]; then
    if [ "$DRY_RUN" = 1 ]; then
        log "would_trigger_glyph=$GLYPH_CUE"
    else
        if "$GLYPH_BIN" cue "$GLYPH_CUE" >/dev/null 2>&1; then
            glyph_triggered=1
        fi
    fi
fi

log "cleared=$cleared_count skipped_symlinks=$skipped_symlinks vault_locked=$vault_locked shared_locked=$shared_locked mappers_closed=$mappers_closed glyph_triggered=$glyph_triggered dry_run=$DRY_RUN"

[ "$errors" -eq 0 ] || exit 1
exit 0
