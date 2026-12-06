#!/system/bin/sh
# SPDX-License-Identifier: GPL-3.0-only
# Apply OCI image layers (gzip tarballs) in order onto a rootfs directory, honoring OCI
# whiteouts: "<dir>/.wh.<name>" deletes <name> from earlier layers, "<dir>/.wh..wh..opq"
# empties <dir> of earlier layers' contents. Marker files are removed afterwards.
#
#   oci-apply-layers.sh <rootfs-dir> <layer.tar.gz>...
#
# Used by parrot-create.sh (as root, inside the loop-mounted image) and by RyuHeart's
# rootless PRoot bootstrap (as the app's own user). Exits 1 on any error. A layer is refused
# before anything changes if it has an absolute or ".." entry, and a whiteout is refused if
# its directory resolves outside the rootfs (e.g. through a symlink), so it can never delete
# files outside the rootfs. Needs only sh, tar, readlink -f, find and rm (toybox/busybox/GNU).

oci_die() {
    echo "[oci] $*" >&2
    exit 1
}

[ $# -ge 2 ] || oci_die "usage: $0 <rootfs-dir> <layer.tar.gz>..."
[ -d "$1" ] || oci_die "no such directory: $1"
ROOT=$(readlink -f "$1") || oci_die "cannot resolve $1"
[ -n "$ROOT" ] && [ "$ROOT" != / ] || oci_die "refusing to apply layers onto '$ROOT'"
shift
for layer in "$@"; do
    [ -f "$layer" ] || oci_die "no such layer: $layer"
done

# Layer listings run to megabytes. Keep each in a file next to the rootfs (no /tmp on Android,
# and mksh has no printf builtin, so a listing must never pass through an argument) and read
# it by redirection, so a failure inside a loop exits the script instead of a subshell.
LIST="$ROOT.oci-list.$$"
trap 'rm -f "$LIST"' EXIT

# Images ship dev/null, dev/tty, ... as device nodes. Only root can create those; rootless,
# leave dev/ empty: PRoot binds the host's /dev over it.
ROOTLESS=0
[ "$(id -u)" = 0 ] || ROOTLESS=1

# Turn listing line $e into its entry name (one leading ./ and one trailing / dropped) and set
# $lt to its hard-link target, if any. Toybox decorates "-t" output: symlinks print as
# "name -> target" (targets are relative to the link and may hold "..", which is normal) and
# hard links as "name link to target" (relative to the rootfs, so ".." there would escape it).
oci_norm() {
    lt=
    case "$e" in
        *" link to "*) lt=${e#* link to }; e=${e%% link to *} ;;
        *" -> "*) e=${e%% -> *} ;;
    esac
    e=${e#./}
    e=${e%/}
    lt=${lt#./}
}

# Refuse a name that is absolute or climbs out with "..".
oci_unsafe() {
    case "$1" in /* | .. | ../* | */../* | */..) return 0 ;; esac
    return 1
}

for layer in "$@"; do
    # GNU tar strips a leading / when listing unless -P, so ask for raw names first; toybox and
    # busybox lack -P but also strip it when extracting, so their plain listing is enough.
    tar -tPzf "$layer" >"$LIST" 2>/dev/null || tar -tzf "$layer" >"$LIST" || oci_die "cannot read layer $layer"

    # Safety pass: refuse the whole layer before anything changes.
    while IFS= read -r e; do
        oci_norm
        oci_unsafe "$e" && oci_die "unsafe entry in $layer: $e"
        [ -n "$lt" ] && oci_unsafe "$lt" && oci_die "unsafe hard link in $layer: $e -> $lt"
    done <"$LIST"

    # Whiteouts next: they act on earlier layers, before this layer's files land.
    while IFS= read -r e; do
        oci_norm
        base=${e##*/}
        case "$base" in .wh.*) ;; *) continue ;; esac
        case "$e" in */*) dir=${e%/*} ;; *) dir= ;; esac
        parent="$ROOT${dir:+/$dir}"
        [ -e "$parent" ] || [ -L "$parent" ] || continue
        real=$(readlink -f "$parent") || oci_die "cannot resolve $parent"
        case "$real" in
            "$ROOT" | "$ROOT"/*) ;;
            *) oci_die "whiteout $e in $layer resolves outside the rootfs ($real)" ;;
        esac
        [ -d "$real" ] || continue
        if [ "$base" = ".wh..wh..opq" ]; then
            find "$real" -mindepth 1 -maxdepth 1 -exec rm -rf {} + || oci_die "cannot empty $real"
        else
            rm -rf "$real/${base#.wh.}" || oci_die "cannot remove $real/${base#.wh.}"
        fi
    done <"$LIST"

    if [ "$ROOTLESS" = 1 ] && grep -q '^\(\./\)\{0,1\}dev/.' "$LIST"; then
        # Needs tar --exclude (toybox, GNU); a tar without it fails here with its own error.
        tar -xzpf "$layer" -C "$ROOT" --exclude='dev/*' --exclude='./dev/*' || oci_die "extract failed: $layer"
        mkdir -p "$ROOT/dev" || oci_die "cannot create $ROOT/dev"
    else
        tar -xzpf "$layer" -C "$ROOT" || oci_die "extract failed: $layer"
    fi

    # Drop the marker files the extract just wrote.
    while IFS= read -r e; do
        oci_norm
        case "${e##*/}" in .wh.*) rm -f "$ROOT/$e" ;; esac
    done <"$LIST"
done
exit 0
