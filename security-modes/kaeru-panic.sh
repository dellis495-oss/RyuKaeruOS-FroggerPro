#!/system/bin/sh
# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: GPL-3.0-only
# Ryū KaeruOS fail-closed covert duress / panic handler (/system_ext/bin/kaeru-panic).
#
# Non-destructive session panic response invoked silently on duress vault unlock,
# dead-man's timeout expiry/tamper, or manual panic trigger:
#   1. Closes every open vault.
#   2. Clears the clipboard bridge files, the Android clipboard and the ryu_shared handoff queue.
#   3. Locks ryu_shared and closes leftover dm-crypt mappers.
#   4. Clears ephemeral caches (zero-overwriting regular files before unlink).
#   5. Emits a covert Glyph Matrix pulse cue if kaeru-glyph is available.
#
# Dead-man's auto-lock timeout policy:
#   --heartbeat                     record current epoch in state/deadman.ts (0600, atomic, no symlink)
#   --deadman-status [--timeout-sec N]  read-only status report
#   --deadman-check --timeout-sec N trigger panic fail-closed if expired or timestamp tampered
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
TIMEOUT_SEC=""
DEADMAN_SKEW_SEC=60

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

_ksl_dir=$(dirname -- "$0")
for _ksl_cand in "$_ksl_dir/kaeru-shell-lib.sh" /system_ext/bin/kaeru-shell-lib.sh /system/bin/kaeru-shell-lib.sh; do
    if [ -f "$_ksl_cand" ] && [ ! -L "$_ksl_cand" ]; then
        # shellcheck disable=SC1090
        . "$_ksl_cand"
        break
    fi
done
command -v kaeru_refuse_symlink_tree >/dev/null 2>&1 || die "missing kaeru-shell-lib.sh"

usage() {
    cat <<'EOF'
usage: kaeru-panic [--trigger|--status|--heartbeat|--deadman-status|--deadman-check --timeout-sec <N>] [--dry-run] [--covert|--quiet] [--root <dir>] [--glyph-cue <cue>]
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
        --heartbeat)
            MODE="heartbeat"
            ;;
        --deadman-status)
            MODE="deadman-status"
            ;;
        --deadman-check)
            MODE="deadman-check"
            ;;
        --timeout-sec)
            [ $# -ge 2 ] || die "--timeout-sec requires a positive integer"
            shift
            TIMEOUT_SEC="$1"
            ;;
        --timeout-sec=*)
            TIMEOUT_SEC="${1#--timeout-sec=}"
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

# Validate timeout when provided (or required for --deadman-check).
if [ -n "$TIMEOUT_SEC" ]; then
    case "$TIMEOUT_SEC" in
        ''|*[!0-9]*|0*)
            die "timeout-sec must be a positive integer"
            ;;
    esac
    if [ "$TIMEOUT_SEC" -gt 31536000 ]; then
        die "timeout-sec exceeds maximum (31536000)"
    fi
elif [ "$MODE" = "deadman-check" ]; then
    die "--deadman-check requires --timeout-sec <N>"
fi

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

# Determine current Unix epoch (allow KAERU_NOW_EPOCH override ONLY for explicit --root host tests).
current_epoch() {
    if [ "$ROOT_EXPLICIT" = 1 ] && [ -n "${KAERU_NOW_EPOCH:-}" ]; then
        case "$KAERU_NOW_EPOCH" in
            ''|*[!0-9]*) die "invalid KAERU_NOW_EPOCH" ;;
        esac
        printf '%s' "$KAERU_NOW_EPOCH"
        return 0
    fi
    date -u +%s
}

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

STATE_DIR="$PREFIX/data/local/kaeru/state"
DEADMAN_FILE="$STATE_DIR/deadman.ts"

# Verify a path is strictly beneath ROOT_PHYS and contains no symlink ancestor below ROOT_PHYS.
path_safe_under_root() {
    target="$1"
    case "$target" in
        "$PREFIX"/*) ;;
        *) return 1 ;;
    esac
    kaeru_refuse_symlink_tree "$target" "$PREFIX"
}

# Evaluate dead-man state without modifying anything.
# Sets globals: dm_configured, dm_last_ts, dm_age_sec, dm_expired, dm_tampered.
eval_deadman() {
    now_ts="$1"
    tmo="${2:-}"
    dm_configured=0
    dm_last_ts=""
    dm_age_sec=""
    dm_expired=0
    dm_tampered=0

    # Check parent directory safety first.
    if [ -L "$STATE_DIR" ]; then
        dm_tampered=1
        return 0
    fi
    if [ -L "$DEADMAN_FILE" ]; then
        dm_tampered=1
        return 0
    fi
    if [ ! -e "$DEADMAN_FILE" ]; then
        return 0
    fi
    dm_configured=1
    if ! path_safe_under_root "$DEADMAN_FILE" || [ ! -f "$DEADMAN_FILE" ]; then
        dm_tampered=1
        return 0
    fi
    raw_ts=$(tr -d ' \t\r\n' < "$DEADMAN_FILE" 2>/dev/null || echo "")
    case "$raw_ts" in
        ''|*[!0-9]*)
            dm_tampered=1
            return 0
            ;;
    esac
    dm_last_ts="$raw_ts"
    # Future timestamp beyond skew tolerance indicates clock rollback or file tamper -> fail closed.
    skew_limit=$((now_ts + DEADMAN_SKEW_SEC))
    if [ "$raw_ts" -gt "$skew_limit" ]; then
        dm_tampered=1
        return 0
    fi
    if [ "$raw_ts" -gt "$now_ts" ]; then
        dm_age_sec=0
    else
        dm_age_sec=$((now_ts - raw_ts))
    fi
    if [ -n "$tmo" ] && [ "$dm_age_sec" -ge "$tmo" ]; then
        dm_expired=1
    fi
}

# --heartbeat: atomically record current timestamp in state/deadman.ts (0600, symlink-refused).
if [ "$MODE" = "heartbeat" ]; then
    now_ts=$(current_epoch)
    if [ "$DRY_RUN" = 1 ]; then
        log "would_write_heartbeat=$now_ts"
        exit 0
    fi
    [ ! -L "$STATE_DIR" ] || die "refusing symlink state directory"
    if [ ! -d "$STATE_DIR" ]; then
        mkdir -p "$STATE_DIR" || die "cannot create state directory"
        chmod 0700 "$STATE_DIR" 2>/dev/null || true
    fi
    path_safe_under_root "$STATE_DIR" || die "unsafe state directory path"
    [ ! -L "$DEADMAN_FILE" ] || die "refusing symlink deadman timestamp file"
    tmp_file=$(mktemp "$STATE_DIR/.deadman.XXXXXX") || die "cannot create temp heartbeat file"
    if ! printf '%s\n' "$now_ts" > "$tmp_file"; then
        rm -f -- "$tmp_file"
        die "failed to write heartbeat"
    fi
    chmod 0600 "$tmp_file" || { rm -f -- "$tmp_file"; die "failed to chmod heartbeat"; }
    mv -f -- "$tmp_file" "$DEADMAN_FILE" || { rm -f -- "$tmp_file"; die "failed to commit heartbeat"; }
    log "deadman_heartbeat=$now_ts"
    exit 0
fi

# --deadman-status: read-only dead-man's timer inspection.
if [ "$MODE" = "deadman-status" ]; then
    now_ts=$(current_epoch)
    eval_deadman "$now_ts" "$TIMEOUT_SEC"
    printf 'deadman_configured=%s\n' "$dm_configured"
    printf 'deadman_last_ts=%s\n' "${dm_last_ts:-0}"
    printf 'deadman_age_sec=%s\n' "${dm_age_sec:-0}"
    printf 'deadman_timeout_sec=%s\n' "${TIMEOUT_SEC:-0}"
    printf 'deadman_expired=%s\n' "$dm_expired"
    printf 'deadman_tampered=%s\n' "$dm_tampered"
    exit 0
fi

# --deadman-check: if not expired and not tampered, exit 0 without touching anything.
if [ "$MODE" = "deadman-check" ]; then
    now_ts=$(current_epoch)
    eval_deadman "$now_ts" "$TIMEOUT_SEC"
    if [ "$dm_tampered" = 0 ] && [ "$dm_configured" = 0 ]; then
        log "deadman_configured=0"
        exit 0
    fi
    if [ "$dm_tampered" = 0 ] && [ "$dm_expired" = 0 ]; then
        log "deadman_ok age_sec=$dm_age_sec timeout_sec=$TIMEOUT_SEC"
        exit 0
    fi
    if [ "$dm_tampered" = 1 ]; then
        log "deadman_tampered=1"
    else
        log "deadman_expired=1 age_sec=$dm_age_sec timeout_sec=$TIMEOUT_SEC"
    fi
    if [ "$DRY_RUN" = 1 ]; then
        log "would_trigger_deadman=1"
    fi
    # Fall through to full panic trigger (respecting DRY_RUN and COVERT).
fi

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
    # Whole 4 KiB blocks, up to 4 MiB: byte by byte took minutes.
    blocks=1024
    [ "$sz" -gt 4194304 ] || blocks=$(((sz + 4095) / 4096))
    [ "$blocks" = 0 ] || dd if=/dev/zero of="$f" bs=4096 count="$blocks" conv=notrunc >/dev/null 2>&1 || true
    rm -f -- "$f" 2>/dev/null || return 1
    return 0
}

# Positional-arg iteration avoids word-splitting bugs when --root contains spaces.
count_entries_in_dirs() {
    total=0
    for d in "$@"; do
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
    label="$1"
    shift
    for d in "$@"; do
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
    cache_n=$(count_entries_in_dirs "$PREFIX/data/local/kaeru/cache" "$PREFIX/data/local/tmp/kaeru-cache" "$PREFIX/tmp/kaeru-ephemeral")
    clip_n=$(count_entries_in_dirs "$PREFIX/data/local/ryu-shared/clip" "$PREFIX/mnt/ryu-shared/clip" "$PREFIX/data/local/kaeru/clip")
    handoff_n=$(count_entries_in_dirs "$PREFIX/data/local/ryu-shared/handoff" "$PREFIX/mnt/ryu-shared/handoff")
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

# Vaults first: whoever holds the phone may switch it off or grab it within seconds.
vault_locked=0
if [ -n "$VAULT_BIN" ]; then
    if [ "$DRY_RUN" = 1 ]; then
        log "would_lock_vault=1"
    else
        if "$VAULT_BIN" close-all >/dev/null 2>&1; then
            vault_locked=1
        else
            errors=$((errors + 1))
        fi
    fi
fi

# The shared folder is only reachable while it is open, so clean it before locking it.
clip_before=$(count_entries_in_dirs "$PREFIX/data/local/ryu-shared/clip" "$PREFIX/mnt/ryu-shared/clip" "$PREFIX/data/local/kaeru/clip")
clear_dir_contents "clip" "$PREFIX/data/local/ryu-shared/clip" "$PREFIX/mnt/ryu-shared/clip" "$PREFIX/data/local/kaeru/clip"
if [ "$DRY_RUN" = 0 ] && [ -n "$CMD_BIN" ]; then
    "$CMD_BIN" clipboard clear >/dev/null 2>&1 || true
fi
log "clip_items=$clip_before"

handoff_before=$(count_entries_in_dirs "$PREFIX/data/local/ryu-shared/handoff" "$PREFIX/mnt/ryu-shared/handoff")
clear_dir_contents "handoff" "$PREFIX/data/local/ryu-shared/handoff" "$PREFIX/mnt/ryu-shared/handoff"
log "handoff_items=$handoff_before"

shared_locked=0
if [ -n "$SHARED_BIN" ]; then
    if [ "$DRY_RUN" = 1 ]; then
        log "would_lock_ryu_shared=1"
    else
        # By force: a shell left open in a chroot must not keep the shared folder readable.
        if "$SHARED_BIN" lock --force >/dev/null 2>&1; then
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

cache_before=$(count_entries_in_dirs "$PREFIX/data/local/kaeru/cache" "$PREFIX/data/local/tmp/kaeru-cache" "$PREFIX/tmp/kaeru-ephemeral")
clear_dir_contents "cache" "$PREFIX/data/local/kaeru/cache" "$PREFIX/data/local/tmp/kaeru-cache" "$PREFIX/tmp/kaeru-ephemeral"
log "cache_items=$cache_before"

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
