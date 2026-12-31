#!/system/bin/sh
# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: GPL-3.0-only
# Tiny zero-dependency POSIX sh/mksh helper library (/system_ext/bin/kaeru-shell-lib.sh).
# Strictly POSIX sh/mksh + sha256sum (NO openssl, NO python3, NO secrets in argv).

# Walk target and its ancestors (stopping at optional base dir or /) rejecting any symlink.
# Returns 0 if safe, 1 if a symlink is encountered.
kaeru_refuse_symlink_tree() {
    _ksl_target="$1"
    _ksl_stop="${2:-/}"
    [ -n "$_ksl_target" ] || return 1
    if [ -n "$_ksl_stop" ] && [ -L "$_ksl_stop" ]; then
        return 1
    fi
    _ksl_cur="$_ksl_target"
    while [ "$_ksl_cur" != "$_ksl_stop" ] && [ "$_ksl_cur" != "/" ] && [ "$_ksl_cur" != "." ] && [ -n "$_ksl_cur" ]; do
        [ ! -L "$_ksl_cur" ] || return 1
        _ksl_next=$(dirname -- "$_ksl_cur")
        [ "$_ksl_next" != "$_ksl_cur" ] || break
        _ksl_cur="$_ksl_next"
    done
    [ ! -L "$_ksl_target" ] || return 1
    return 0
}

# Validate a safe single-segment label (no leading dot, no '..', [A-Za-z0-9._-], <= 64 chars).
kaeru_validate_safe_label() {
    case "${1:-}" in
        ""|.*|*..*|*[!A-Za-z0-9._-]*) return 1 ;;
    esac
    [ "${#1}" -le 64 ]
}

# Validate a safe relative path (no empty, leading /, backslash, '..', './', '//').
kaeru_validate_safe_relpath() {
    case "${1:-}" in
        ""|/*|*\\*|..|../*|*/..|*/../*|./*|*/./*|*//*) return 1 ;;
    esac
    return 0
}

# Validate a lowercase 64-char SHA-256 hex digest.
kaeru_validate_sha256() {
    case "${1:-}" in
        *[!0-9a-f]*) return 1 ;;
    esac
    [ "${#1}" -eq 64 ]
}

# Compute lowercase SHA-256 hex digest of a regular file using sha256sum only.
kaeru_sha256_file() {
    [ -n "${1:-}" ] && [ ! -L "$1" ] && [ -f "$1" ] || return 1
    sha256sum -- "$1" | awk '{print $1}'
}

# Atomically copy src to dst with mode 0600, refusing symlink parent/destination/source.
kaeru_atomic_copy_0600() {
    _ksl_src="$1"
    _ksl_dst="$2"
    [ -n "$_ksl_src" ] && [ -n "$_ksl_dst" ] || return 1
    [ ! -L "$_ksl_src" ] && [ -f "$_ksl_src" ] || return 1
    _ksl_dir=$(dirname -- "$_ksl_dst")
    [ ! -L "$_ksl_dir" ] && [ -d "$_ksl_dir" ] || return 1
    [ ! -L "$_ksl_dst" ] || return 1
    _ksl_tmp=$(mktemp "$_ksl_dir/.ktmp.XXXXXX") || return 1
    if ! chmod 0600 "$_ksl_tmp" || ! cat -- "$_ksl_src" > "$_ksl_tmp" || ! mv -f -- "$_ksl_tmp" "$_ksl_dst"; then
        rm -f -- "$_ksl_tmp"
        return 1
    fi
    return 0
}
