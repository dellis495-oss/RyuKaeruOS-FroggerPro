#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-only
# Prepares a chroot for the Kaeru Assistant engine (Claude Code). Runs INSIDE the chroot as chroot
# root, through ba-enter.sh:
#   kaeru-ai-setup.sh install   create the kaeru-ai user, the HOMEs and the engine (idempotent)
#   kaeru-ai-setup.sh check     print user=, homes=, engine=; exit 0 only if all three are ok
#
# Works on Alpine (busybox adduser/addgroup), Debian-family (useradd/groupadd) and Arch (useradd):
# the tools are detected, never the distro name.
#
# Environment:
#   KAERU_AI_SKIP_INSTALL=1   skip Anthropic's installer (the test uses this)
#   KAERU_AI_UPDATE=1         run the installer again even if the engine is already present
#   KAERU_AI_TEST=1           enables the two host-test knobs below; ignored without it
#   KAERU_AI_PREFIX=DIR       (test) absolute DIR: put the HOMEs and /opt/kaeru-ai under DIR
#   KAERU_AI_SKIP_ACCOUNT=1   (test) leave /etc/passwd and /etc/group alone

umask 022

UID_AI=2990
GID_AI=2990
NAME=kaeru-ai
INET_GID=3003
INET_NAME=aid_inet

P=""
SKIP_ACCOUNT=0
if [ "${KAERU_AI_TEST:-0}" = 1 ]; then
    P="${KAERU_AI_PREFIX:-}"
    SKIP_ACCOUNT="${KAERU_AI_SKIP_ACCOUNT:-0}"
    case "$P" in "" | /*) ;; *) echo "kaeru-ai-setup: KAERU_AI_PREFIX must be absolute" >&2; exit 1 ;; esac
fi
OPT="$P/opt/kaeru-ai"
STATE="$P/var/lib/kaeru-ai"
ENGINE="$OPT/bin/claude"
HOMES="observer operator admin"

die() { echo "kaeru-ai-setup: $*" >&2; exit 1; }
have() { command -v "$1" >/dev/null 2>&1; }

# group_name_of GID: the name of the group with that gid, empty if none.
group_name_of() { awk -F: -v g="$1" '$3 == g { print $1; exit }' /etc/group 2>/dev/null; }
# user_field NAME N: field N of the passwd entry NAME (3 = uid, 4 = gid), empty if no such user.
user_field() { awk -F: -v u="$1" -v n="$2" '$1 == u { print $n; exit }' /etc/passwd 2>/dev/null; }
# in_group USER GROUPNAME: success if USER is listed as a member of GROUPNAME.
in_group() {
    awk -F: -v g="$2" -v u="$1" '$1 == g { n = split($4, m, ","); for (i = 1; i <= n; i++) if (m[i] == u) f = 1 } END { exit !f }' /etc/group 2>/dev/null
}
owner_mode() { stat -c '%u %a' "$1" 2>/dev/null; }

nologin_shell() {
    for s in /usr/sbin/nologin /sbin/nologin /usr/bin/nologin /bin/false; do
        [ -x "$s" ] && { echo "$s"; return; }
    done
    echo /bin/false
}

ensure_account() {
    # Group 3003 (Android inet): reuse whatever name holds the gid, else create aid_inet.
    inet=$(group_name_of "$INET_GID")
    if [ -z "$inet" ]; then
        if have groupadd; then groupadd -g "$INET_GID" "$INET_NAME"
        elif have addgroup; then addgroup -g "$INET_GID" "$INET_NAME"
        else die "neither groupadd nor addgroup found"; fi
        inet=$INET_NAME
    fi

    # Primary group 2990.
    ai_grp=$(group_name_of "$GID_AI")
    if [ -z "$ai_grp" ]; then
        if have groupadd; then groupadd -g "$GID_AI" "$NAME"
        elif have addgroup; then addgroup -g "$GID_AI" "$NAME"
        else die "neither groupadd nor addgroup found"; fi
        ai_grp=$NAME
    fi

    # User 2990: no login shell, no real home (the per-level HOMEs are set by the app).
    cur_uid=$(user_field "$NAME" 3)
    if [ -z "$cur_uid" ]; then
        if [ -n "$(awk -F: -v u="$UID_AI" '$3 == u { print $1; exit }' /etc/passwd)" ]; then
            die "uid $UID_AI is taken by another user"
        fi
        sh_path=$(nologin_shell)
        if have useradd; then
            useradd -u "$UID_AI" -g "$GID_AI" -M -d "$STATE" -s "$sh_path" "$NAME"
        elif have adduser; then
            adduser -D -H -u "$UID_AI" -G "$ai_grp" -h "$STATE" -s "$sh_path" "$NAME"
        else die "neither useradd nor adduser found"; fi
    elif [ "$cur_uid" != "$UID_AI" ]; then
        die "user $NAME exists with uid $cur_uid, expected $UID_AI"
    fi

    # Supplementary group 3003.
    if ! in_group "$NAME" "$inet"; then
        if have usermod; then usermod -aG "$inet" "$NAME"
        elif have gpasswd; then gpasswd -a "$NAME" "$inet" >/dev/null
        elif have addgroup; then addgroup "$NAME" "$inet"
        else die "no tool to add $NAME to group $inet"; fi
    fi
}

# as_ai CMD...: run CMD as uid/gid 2990 with no other groups. Tools are detected; returns 127 if none
# exists, so the caller can skip the step instead of doing it as root.
as_ai() {
    if have setpriv; then setpriv --reuid "$UID_AI" --regid "$GID_AI" --clear-groups "$@"
    elif chroot --help 2>&1 | grep -q userspec; then chroot --userspec "$UID_AI:$GID_AI" / "$@"
    elif have su && [ -n "$(user_field "$NAME" 3)" ]; then
        su -s /bin/sh "$NAME" -c 'exec "$@"' sh "$@"
    else return 127; fi
}

# mkhome DIR OWNER: DIR and DIR/work, mode 0700.
# Root touches only DIR itself, which sits in the root-owned $STATE (uid 2990 cannot rename or
# replace it). Nothing INSIDE a 2990-owned DIR is ever created, chowned or chmodded as root: 2990
# controls that content and could plant a symlink for root to follow. work/ is made as 2990.
mkhome() {
    if [ -L "$1" ] || { [ -e "$1" ] && [ ! -d "$1" ]; }; then rm -f "$1" || die "cannot replace $1"; fi
    mkdir -p "$1" || die "cannot create $1"
    chown -h "$2:$2" "$1" || die "chown failed on $1"
    chmod 0700 "$1"
    if [ "$2" = 0 ]; then
        mkdir -p "$1/work" && chmod 0700 "$1/work"   # root-only tree: nothing untrusted in it
    else
        # work may be a symlink planted by 2990: unlink it (never followed), then recreate it, all as 2990.
        as_ai sh -c 'cd "$1" && { [ ! -L work ] || rm -f work; } && { [ -d work ] || mkdir work; } && chmod 0700 work' sh "$1" </dev/null >/dev/null 2>&1
        rc=$?
        [ "$rc" = 0 ] || [ "$rc" = 127 ] || echo "kaeru-ai-setup: could not prepare $1/work (the engine creates it)" >&2
    fi
}

ensure_homes() {
    mkdir -p "$STATE"
    chown 0:0 "$STATE"
    chmod 0755 "$STATE"
    mkhome "$STATE/observer" "$UID_AI"
    mkhome "$STATE/operator" "$UID_AI"
    mkhome "$STATE/admin" 0
}

install_engine() {
    if [ -x "$ENGINE" ] && [ "${KAERU_AI_UPDATE:-0}" != 1 ]; then return 0; fi
    have curl || die "curl is needed for the engine installer (install it in the chroot first)"
    have bash || die "bash is needed for the engine installer (install it in the chroot first)"
    mkdir -p "$OPT/install" "$OPT/bin"
    # A failed download must not re-copy a stale binary from an earlier run.
    rm -rf "$OPT/install/.local" "$OPT/install/install.sh"
    curl --proto '=https' --tlsv1.2 -fsSL -o "$OPT/install/install.sh" https://claude.ai/install.sh \
        || die "could not download the engine installer"
    [ -s "$OPT/install/install.sh" ] || die "engine installer download is empty"
    # The installer puts the binary under $HOME/.local; the HOME is private to this step.
    HOME="$OPT/install" bash "$OPT/install/install.sh" || die "engine installer failed"
    built="$OPT/install/.local/bin/claude"
    [ -e "$built" ] || die "installer did not produce $built"
    cp -L "$built" "$ENGINE.new" || die "cannot copy the engine"
    chmod 0755 "$ENGINE.new"
    mv -f "$ENGINE.new" "$ENGINE"
}

lock_engine() {
    mkdir -p "$OPT/bin"
    chown -R 0:0 "$OPT"
    chmod -R go-w "$OPT"
    chmod 0755 "$OPT" "$OPT/bin"
    [ -e "$ENGINE" ] && chmod 0755 "$ENGINE"
    return 0
}

do_install() {
    [ "$(id -u)" = 0 ] || die "must run as root"
    [ "$SKIP_ACCOUNT" = 1 ] || ensure_account
    ensure_homes
    mkdir -p "$OPT/bin"
    [ "${KAERU_AI_SKIP_INSTALL:-0}" = 1 ] || install_engine
    lock_engine
}

do_check() {
    bad=0
    uid=$(user_field "$NAME" 3)
    gid=$(user_field "$NAME" 4)
    if [ "$uid" = "$UID_AI" ] && [ "$gid" = "$GID_AI" ] && id -G "$NAME" 2>/dev/null | tr ' ' '\n' | grep -qx "$INET_GID"; then
        echo "user=ok"
    else
        echo "user=missing"; bad=1
    fi

    homes=ok
    for h in $HOMES; do
        want="$UID_AI 700"
        [ "$h" = admin ] && want="0 700"
        for d in "$STATE/$h" "$STATE/$h/work"; do
            [ "$d" = "$STATE/$h/work" ] && [ ! -e "$d" ] && [ ! -L "$d" ] && continue
            if [ "$(owner_mode "$d")" != "$want" ]; then homes="bad:${d#"$P"}"; break 2; fi
        done
    done
    echo "homes=$homes"
    [ "$homes" = ok ] || bad=1

    if [ -x "$ENGINE" ] && ver=$("$ENGINE" --version 2>/dev/null) && [ -n "$ver" ]; then
        echo "engine=$ver"
    else
        echo "engine=missing"; bad=1
    fi
    return "$bad"
}

case "${1:-}" in
    install) do_install ;;
    check) do_check ;;
    *) echo "usage: kaeru-ai-setup.sh install|check" >&2; exit 2 ;;
esac
