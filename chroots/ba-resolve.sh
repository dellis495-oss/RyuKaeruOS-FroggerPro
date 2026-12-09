#!/bin/bash
# Run INSIDE the BlackArch chroot: find which members of the given BlackArch groups can
# actually be installed on aarch64 (many depend on x86-only packages, and pacman refuses a
# whole group if any member is unresolvable). Resolves only; installs nothing.
#
#   ba-resolve blackarch-wireless blackarch-scanner ...   (inside the chroot)
# Writes /root/ba-installable.txt, /root/ba-unresolvable.txt, and
# /root/ba-unresolvable-reasons.log, then prints a summary.

set -u
[ $# -gt 0 ] || { echo "usage: $0 <blackarch-group>..." >&2; exit 2; }

ok=/root/ba-installable.txt
bad=/root/ba-unresolvable.txt
reasons=/root/ba-unresolvable-reasons.log
: > "$ok"; : > "$bad"; : > "$reasons"

pacman -Sgq "$@" | sort -u > /root/ba-candidates.txt
total=$(wc -l < /root/ba-candidates.txt)
echo "checking $total packages from: $*"

# Load already-installed packages once (avoids spawning pacman -Qq thousands of times).
declare -A installed=()
while IFS= read -r p; do
    [ -n "$p" ] && installed["$p"]=1
done < <(pacman -Qq 2>/dev/null)

pending=()
already=0
while IFS= read -r pkg; do
    [ -n "$pkg" ] || continue
    if [ -n "${installed[$pkg]+x}" ]; then
        echo "$pkg" >> "$ok"
        already=$((already + 1))
    else
        pending+=("$pkg")
    fi
done < /root/ba-candidates.txt

echo "already installed: $already; resolving ${#pending[@]} remaining in batches..."

# Batch-check with binary bisect on failure: passing chunks of 64 resolve in a single
# pacman call (~15-20x faster than checking 2,600+ packages one by one), while mutual
# conflicts inside a chunk automatically split apart and still resolve individually.
resolve_batch() {
    local count=$#
    [ "$count" -eq 0 ] && return 0
    if [ "$count" -eq 1 ]; then
        local pkg="$1"
        local err
        if err=$(yes "" | pacman -Sp --needed --print-format '%n' -- "$pkg" 2>&1 >/dev/null); then
            echo "$pkg" >> "$ok"
        else
            echo "$pkg" >> "$bad"
            printf '%s: %s\n' "$pkg" "$(printf '%s\n' "$err" | grep -E 'error:|warning:' | head -n 2 | tr '\n' ' ')" >> "$reasons"
        fi
        return 0
    fi

    if yes "" | pacman -Sp --needed --print-format '%n' -- "$@" >/dev/null 2>&1; then
        printf '%s\n' "$@" >> "$ok"
        return 0
    fi

    local mid=$((count / 2))
    resolve_batch "${@:1:mid}"
    resolve_batch "${@:mid+1}"
}

chunk_size=64
n_pending=${#pending[@]}
for ((i = 0; i < n_pending; i += chunk_size)); do
    chunk=("${pending[@]:i:chunk_size}")
    resolve_batch "${chunk[@]}"
    done_count=$((i + ${#chunk[@]}))
    if [ $((done_count % 256)) -eq 0 ] || [ "$done_count" -eq "$n_pending" ]; then
        echo "  progress: $done_count / $n_pending checked (installable: $(wc -l < "$ok"), unresolvable: $(wc -l < "$bad"))"
    fi
done

echo "installable on aarch64: $(wc -l < "$ok") of $total"
echo "unresolvable (skipped): $(wc -l < "$bad") (see $reasons)"
size=$(yes "" | pacman -Sp --needed --print-format '%s' $(cat "$ok") 2>/dev/null \
    | grep -E '^[0-9]+$' | awk '{t+=$1} END {printf "%.2f", t/2^30}')
echo "combined download (tools + dependencies): ${size:-0.00} GiB"
