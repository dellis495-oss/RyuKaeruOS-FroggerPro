#!/system/bin/sh
# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: GPL-3.0-only
# Install the Ryū KaeruOS AERA recovery plugins shipped in /system_ext/etc/aera-plugins into
# internal storage (/sdcard/AERA/plugins), the only place AERA loads plugins from, so they are
# there after a clean flash and get updated by OTAs. Started by init once user 0's storage is
# unlocked (init.kaeru-aera-plugins.rc).
#
# A plugin is (re)installed when it is missing, or when the installed copy is the one this script
# put there and the ROM now ships a different build. A copy the user replaced (pushed with
# aera-plugins.sh, or installed from AERA's Plugin Manager) is left alone.

SRC=/system_ext/etc/aera-plugins
DST=/data/media/0/AERA/plugins
STATE_DIR=/data/local/kaeru
STATE=$STATE_DIR/aera-plugins.installed   # "<id> <payload_sha256>" of what this script installed

log() { /system/bin/log -p i -t kaeru-aera-plugins "$*" 2>/dev/null; echo "[kaeru-aera-plugins] $*"; }

payload_sha() {
    sed -n 's/.*"payload_sha256"[[:space:]]*:[[:space:]]*"\([0-9a-f]*\)".*/\1/p' "$1" 2>/dev/null | head -n 1
}

# Match what AERA and adb create there: root:media_rw, setgid group-writable dirs, media label.
fix_perms() {
    chown -R root:media_rw "$1" 2>/dev/null
    find "$1" -type d -exec chmod 2770 {} + 2>/dev/null
    find "$1" -type f -exec chmod 0660 {} + 2>/dev/null
    chcon -R u:object_r:media_rw_data_file:s0 "$1" 2>/dev/null
}

[ -d "$SRC" ] || exit 0
# The ce_available trigger fires once the storage is unlocked; wait briefly in case it lags.
i=0
while [ ! -d /data/media/0 ] && [ "$i" -lt 60 ]; do
    sleep 1
    i=$((i + 1))
done
[ -d /data/media/0 ] || { log "internal storage not available; skipping"; exit 0; }

for d in /data/media/0/AERA "$DST"; do
    if [ ! -d "$d" ]; then
        mkdir -p "$d" && fix_perms "$d"
    fi
done
mkdir -p "$STATE_DIR" && chmod 700 "$STATE_DIR"
[ -f "$STATE" ] || : > "$STATE"
chmod 600 "$STATE"

new_state=""
for src_dir in "$SRC"/*; do
    [ -f "$src_dir/plugin.json" ] || continue
    id=${src_dir##*/}
    ours=$(payload_sha "$src_dir/plugin.json")
    [ -n "$ours" ] || continue
    have=$(payload_sha "$DST/$id/plugin.json")
    last=$(awk -v id="$id" '$1 == id { print $2; exit }' "$STATE")
    record=$last

    if [ "$have" = "$ours" ]; then
        record=$ours                         # already current
    elif [ -z "$have" ] || [ "$have" = "$last" ]; then
        tmp="$DST/.$id.new"
        rm -rf "$tmp"
        if mkdir -p "$tmp" && cp "$src_dir"/* "$tmp"/ && fix_perms "$tmp" \
            && rm -rf "${DST:?}/$id" && mv "$tmp" "$DST/$id"; then
            record=$ours
            if [ -z "$have" ]; then log "installed $id"; else log "updated $id"; fi
        else
            rm -rf "$tmp"
            log "WARNING: could not install $id"
        fi
    else
        log "kept user-installed $id"
    fi
    [ -n "$record" ] && new_state="$new_state$id $record
"
done

printf '%s' "$new_state" > "$STATE.tmp" && mv -f "$STATE.tmp" "$STATE"
chmod 600 "$STATE"
