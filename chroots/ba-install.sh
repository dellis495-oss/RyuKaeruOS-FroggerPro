#!/bin/bash
# Run INSIDE the BlackArch chroot: sync/upgrade base packages first, then install every
# package listed (one per line) in batches so one conflicting or broken package can't abort
# the whole run. A failed batch is retried package by package (with file-conflict overwrite
# and transient network retry); anything that still fails is recorded in
# /root/ba-install-failed.txt with error details in /root/ba-install-failed.log.
# pacman's package cache is cleared after each batch to keep the image small.
#
#   ba-install [list]   (default /root/ba-installable.txt, from ba-resolve.sh)

set -u
list=${1:-/root/ba-installable.txt}
failed=/root/ba-install-failed.txt
failed_log=/root/ba-install-failed.log
batch_size=50
: > "$failed"
: > "$failed_log"

if [ ! -f "$list" ]; then
    echo "ERROR: package list not found: $list" >&2
    exit 1
fi

mapfile -t pkgs < <(grep -v '^\s*$' "$list")
total=${#pkgs[@]}
echo "== $(date '+%F %T') syncing & upgrading base system before installing $total packages..."
yes "" | pacman -Syu --noconfirm || echo "!! warning: base pacman -Syu reported errors; continuing with package batches"
yes | pacman -Scc >/dev/null 2>&1

echo "== $(date '+%F %T') installing $total packages from $list in batches of $batch_size"

install_batch() { yes "" | pacman -S --needed --noconfirm -- "$@"; }

install_single() {
    local p="$1"
    local tmp
    tmp=$(mktemp)
    if yes "" | pacman -S --needed --noconfirm -- "$p" 2>"$tmp"; then
        rm -f "$tmp"
        return 0
    fi
    # Common in BlackArch: two tools ship an overlapping file path.
    if grep -qiE 'exists in filesystem' "$tmp"; then
        echo "   -> retrying $p with --overwrite '*'"
        if yes "" | pacman -S --needed --noconfirm --overwrite '*' -- "$p" 2>"$tmp"; then
            rm -f "$tmp"
            return 0
        fi
    fi
    # Transient mirror / DNS glitch: brief pause and retry once.
    if grep -qiE 'failed retrieving file|Could not resolve host|Operation too slow|Connection timed out|HTTP|SSL' "$tmp"; then
        echo "   -> transient download error on $p; retrying in 3s..."
        sleep 3
        if yes "" | pacman -S --needed --noconfirm -- "$p" 2>"$tmp"; then
            rm -f "$tmp"
            return 0
        fi
    fi
    {
        echo "=== $p ==="
        tail -n 6 "$tmp"
    } >> "$failed_log"
    rm -f "$tmp"
    return 1
}

for ((i = 0; i < total; i += batch_size)); do
    batch=("${pkgs[@]:i:batch_size}")
    echo "== $(date '+%T') batch $((i / batch_size + 1)): packages $((i + 1))-$((i + ${#batch[@]})) of $total"
    if ! install_batch "${batch[@]}"; then
        echo "-- batch failed; retrying its packages one at a time"
        for p in "${batch[@]}"; do
            if ! install_single "$p"; then
                echo "!! failed: $p"
                echo "$p" >> "$failed"
            fi
        done
    fi
    yes | pacman -Scc >/dev/null 2>&1
    df -h / | tail -1
done

echo "== $(date '+%F %T') done: $(pacman -Qq | wc -l) packages installed in total; $(wc -l < "$failed") failed (see $failed and $failed_log)"
