#!/system/bin/sh
# Install the KernelSU-Next manager that ships in the ROM (started by init.frogger-ksunext.rc).
#
# KernelSU-Next only recognizes a manager under /data/app, so the ROM carries the APK in
# /system_ext/etc/froggerpro/ and installs it here. It installs when the ROM's APK differs from
# the one last installed (first boot after a wipe, or a ROM with a newer manager). If you
# uninstall the manager yourself it stays uninstalled until the ROM ships a different APK;
# delete /data/local/froggerpro/ksunext-manager.sha256 and reboot to get it back.

APK=/system_ext/etc/froggerpro/KernelSU_Next.apk
PKG=com.rifsxd.ksunext
DIR=/data/local/froggerpro
LOG="$DIR/ksunext-manager.log"
STAMP="$DIR/ksunext-manager.sha256"

mkdir -p "$DIR" && chmod 0700 "$DIR"
exec >>"$LOG" 2>&1
echo "== $(date '+%F %T') frogger-ksunext-manager"

[ -f "$APK" ] || { echo "no $APK in this ROM; nothing to do"; exit 0; }
want=$(sha256sum "$APK" | cut -d' ' -f1)
have=$(cat "$STAMP" 2>/dev/null)

grant_default_root() {
    grant_stamp="$DIR/chroots-root-granted"
    target_pkg="org.froggerpro.chroots"
    [ -f "$grant_stamp" ] && return 0

    ksud=""
    if [ -x /data/adb/ksud ]; then
        ksud="/data/adb/ksud"
    else
        mgr_apk=$(pm path "$PKG" 2>/dev/null | sed -n 's/^package://p' | head -n 1)
        if [ -n "$mgr_apk" ] && [ -x "$(dirname "$mgr_apk")/lib/arm64/libksud.so" ]; then
            ksud="$(dirname "$mgr_apk")/lib/arm64/libksud.so"
        fi
    fi
    [ -n "$ksud" ] || { echo "ksud not found yet; skipping default root grant for $target_pkg"; return 0; }

    app_uid=$(pm list packages -U --user 0 "$target_pkg" 2>/dev/null | awk -v p="package:$target_pkg" '$1 == p { sub(/^uid:/, "", $2); print $2; exit }')
    [ -n "$app_uid" ] || app_uid=$(awk -v p="$target_pkg" '$1 == p { print $2; exit }' /data/system/packages.list 2>/dev/null)
    [ -n "$app_uid" ] || { echo "$target_pkg not found; skipping default root grant"; return 0; }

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

if [ "$want" = "$have" ]; then
    if pm path "$PKG" >/dev/null 2>&1; then
        echo "manager $want already installed"
        grant_default_root
    else
        echo "manager $want was installed before and has been removed; delete $STAMP to reinstall"
    fi
    exit 0
fi

# boot_completed is set before every package manager command is ready on some boots.
i=0
while [ "$i" -lt 60 ] && ! pm path android >/dev/null 2>&1; do sleep 2; i=$((i + 1)); done

if out=$(pm install -r "$APK" 2>&1); then
    echo "$out"
    echo "$want" > "$STAMP"
    echo "installed $PKG from $APK"
    grant_default_root
else
    echo "$out"
    case "$out" in
        *UPDATE_INCOMPATIBLE*)
            echo "A $PKG signed with a different key is installed. Uninstall it" \
                 "(pm uninstall $PKG) and reboot to get the ROM's manager." ;;
    esac
    exit 1
fi
