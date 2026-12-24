#!/system/bin/sh
# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: GPL-3.0-only
# Install the KernelSU-Next manager that ships in the ROM (started by init.frogger-ksunext.rc).
#
# KernelSU-Next only recognizes a manager under /data/app, so the ROM carries the APK in
# /system_ext/etc/froggerpro/ and installs it here. It installs when the ROM's APK differs from
# the one last installed (first boot after a wipe, or a ROM with a newer manager). If you
# uninstall the manager yourself it stays uninstalled until the ROM ships a different APK;
# delete /data/local/froggerpro/ksunext-manager.sha256 and reboot to get it back.

APK="${FROGGER_KSUNEXT_APK:-/system_ext/etc/froggerpro/KernelSU_Next.apk}"
PKG=com.rifsxd.ksunext
DIR="${FROGGER_KSUNEXT_DIR:-/data/local/froggerpro}"
LOG="$DIR/ksunext-manager.log"
STAMP="$DIR/ksunext-manager.sha256"

# ROM-shipped RyuHeart + Kaeru suite apps that invoke su (least privilege: non-root apps
# such as Camera, QR, Keyboard, OSINT, Launcher and Glyph are intentionally excluded).
DEFAULT_ROOT_PKGS="
    org.froggerpro.ryuheart
    org.froggerpro.files
    org.froggerpro.dolphy
    org.froggerpro.privacyaudit
    org.froggerpro.assistant
    org.froggerpro.recon
"

mkdir -p "$DIR" && chmod 0700 "$DIR"
exec >>"$LOG" 2>&1
echo "== $(date '+%F %T') frogger-ksunext-manager"

[ -f "$APK" ] || { echo "no $APK in this ROM; nothing to do"; exit 0; }
want=$(sha256sum "$APK" | cut -d' ' -f1)
have=$(cat "$STAMP" 2>/dev/null)

find_verified_ksud() {
    if [ -x "${FROGGER_KSUD:-/data/adb/ksud}" ]; then
        echo "${FROGGER_KSUD:-/data/adb/ksud}"
        return 0
    fi
    mgr_apk=$(pm path "$PKG" 2>/dev/null | sed -n 's/^package://p' | head -n 1)
    if [ -n "$mgr_apk" ] && [ -f "$mgr_apk" ] && [ ! -L "$mgr_apk" ]; then
        # Verify installed manager APK matches the ROM-shipped KernelSU_Next.apk before executing libksud.so as root.
        mgr_hash=$(sha256sum "$mgr_apk" 2>/dev/null | cut -d' ' -f1)
        if [ "$mgr_hash" = "$want" ] && [ -x "$(dirname "$mgr_apk")/lib/arm64/libksud.so" ]; then
            echo "$(dirname "$mgr_apk")/lib/arm64/libksud.so"
            return 0
        fi
        echo "WARN: installed $PKG hash mismatch ($mgr_hash != $want); refusing to execute untrusted libksud.so" >&2
    fi
    return 1
}

revoke_legacy_chroots_root() {
    ksud="$1"
    legacy_pkg="org.froggerpro.chroots"
    legacy_stamp="$DIR/chroots-root-granted"
    # Only revoke if the legacy package is no longer installed on a read-only system partition.
    legacy_path=$(pm path "$legacy_pkg" 2>/dev/null | sed -n 's/^package://p' | head -n 1)
    case "$legacy_path" in
        /system_ext/*|/system/*|/product/*) return 0 ;;
    esac
    if [ -f "$legacy_stamp" ]; then
        rm -f "$legacy_stamp"
        legacy_uid=$(awk -v p="$legacy_pkg" '$1 == p { print $2; exit }' /data/system/packages.list 2>/dev/null)
        case "$legacy_uid" in
            ""|*[!0-9]*) legacy_uid=0 ;;
        esac
        if [ "$legacy_uid" -gt 0 ]; then
            "$ksud" profile set - <<EOF >/dev/null 2>&1 && echo "revoked legacy root profile for $legacy_pkg (uid $legacy_uid)"
{
  "key": "$legacy_pkg",
  "uid": $legacy_uid,
  "allow_su": false
}
EOF
        fi
    fi
}

grant_pkg_default_root() {
    ksud="$1"
    target_pkg="$2"
    # One stamp per package so revoking an app in KernelSU-Next stays revoked across reboots.
    grant_stamp="$DIR/root-granted-$target_pkg"

    [ -f "$grant_stamp" ] && return 0

    # Only pre-grant root to a ROM-shipped system_ext/system/product APK.
    target_path=$(pm path "$target_pkg" 2>/dev/null | sed -n 's/^package://p' | head -n 1)
    [ -n "$target_path" ] || return 0
    case "$target_path" in
        /system_ext/*|/system/*|/product/*) ;;
        *) echo "refusing default root grant: $target_pkg not on system partition (path=$target_path)"; return 0 ;;
    esac

    app_uid=$(pm list packages -U --user 0 "$target_pkg" 2>/dev/null | awk -v p="package:$target_pkg" '$1 == p { sub(/^uid:/, "", $2); print $2; exit }')
    [ -n "$app_uid" ] || app_uid=$(awk -v p="$target_pkg" '$1 == p { print $2; exit }' /data/system/packages.list 2>/dev/null)
    case "$app_uid" in
        ""|*[!0-9]*) echo "$target_pkg UID invalid (${app_uid:-empty}); skipping default root grant"; return 0 ;;
    esac

    # Respect an explicit existing KernelSU profile if one is already stored.
    if "$ksud" profile get "$target_pkg" --uid "$app_uid" 2>/dev/null | grep -q '"stored"[[:space:]]*:[[:space:]]*true'; then
        echo "existing KernelSU profile found for $target_pkg (uid $app_uid); keeping it"
        touch "$grant_stamp"
        return 0
    fi

    if "$ksud" profile set - <<EOF
{
  "key": "$target_pkg",
  "uid": $app_uid,
  "allow_su": true,
  "root": {
    "use_default": true,
    "uid": 0,
    "gid": 0,
    "groups": [0],
    "capabilities": [],
    "selinux_domain": "u:r:ksu:s0",
    "namespace": "inherited",
    "flags": []
  }
}
EOF
    then
        echo "pre-granted KernelSU root to $target_pkg (uid $app_uid)"
        touch "$grant_stamp"
    else
        echo "WARN: failed to pre-grant KernelSU root to $target_pkg (uid $app_uid)"
    fi
}

grant_default_root() {
    ksud=$(find_verified_ksud) || {
        echo "verified ksud not found yet; skipping default root grants"
        return 0
    }
    revoke_legacy_chroots_root "$ksud"

    for target_pkg in $DEFAULT_ROOT_PKGS; do
        grant_pkg_default_root "$ksud" "$target_pkg"
    done
}

# boot_completed is set before every package manager command is ready on some boots;
# wait before checking pm path in either the already-installed or fresh-install paths.
i=0
while [ "$i" -lt 60 ] && ! pm path android >/dev/null 2>&1; do sleep 2; i=$((i + 1)); done

if [ "$want" = "$have" ]; then
    if pm path "$PKG" >/dev/null 2>&1; then
        echo "manager $want already installed"
        grant_default_root
    else
        echo "manager $want was installed before and has been removed; delete $STAMP to reinstall"
    fi
    exit 0
fi

install_manager() {
    if out=$(pm install -r "$APK" 2>&1); then
        echo "$out"
        echo "$want" > "$STAMP"
        echo "installed $PKG from $APK"
        grant_default_root
        return 0
    fi
    echo "$out"
    case "$out" in *UPDATE_INCOMPATIBLE*) return 2 ;; esac
    return 1
}

install_manager
rc=$?
if [ "$rc" -eq 2 ]; then
    # Signing key changed (2026-12: releasekey -> dedicated ksu_manager key). Replace the old
    # manager automatically only when it is exactly the APK a previous ROM shipped (its sha256
    # is our stamp); anything else was installed by the user, so leave it alone.
    old_apk=$(pm path "$PKG" 2>/dev/null | sed -n 's/^package://p' | head -n 1)
    old_hash=$(sha256sum "$old_apk" 2>/dev/null | cut -d' ' -f1)
    if [ -n "$have" ] && [ "$old_hash" = "$have" ]; then
        echo "replacing previous ROM manager ($old_hash) signed with the old key"
        pm uninstall "$PKG" && install_manager && exit 0
        exit 1
    fi
    echo "A $PKG signed with a different key is installed. Uninstall it"          "(pm uninstall $PKG) and reboot to get the ROM's manager."
fi
[ "$rc" -eq 0 ] || exit 1
