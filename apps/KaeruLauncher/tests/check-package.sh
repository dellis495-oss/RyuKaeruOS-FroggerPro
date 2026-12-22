#!/usr/bin/env bash
# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: GPL-3.0-only
# Static checks for KaeruLauncher packaging and the Trebuchet replacement.
set -uo pipefail
DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"      # apps/KaeruLauncher
DEV="$(cd "$DIR/../.." && pwd)"                               # device repo root
ROOT="${ANDROID_ROOT:-$(cd "$DEV/../../.." && pwd)}"
BP="$DIR/launcher3/Android.bp"
fail() { echo "FAIL $*"; exit 1; }
ok() { echo "ok   $*"; }

grep -q 'name: "KaeruLauncher",' "$BP" || fail "android_app KaeruLauncher"; ok "app module"
grep -q 'package_name: "org.froggerpro.launcher"' "$BP" || fail "package_name"; ok "package_name"
app="$(sed -n '/^android_app {/,/^}/p' "$BP")"
for o in Launcher3QuickStep Launcher3QuickStepGo Launcher3Overlay Home Launcher2 Launcher3 QuickSearchBox; do
  grep -q "\"$o\"" <<<"$app" || fail "override $o"
done; ok "overrides"
for k in platform_apis privileged system_ext_specific; do grep -q "$k: true" <<<"$app" || fail "$k"; done; ok "platform_apis/privileged/system_ext"
grep -rqE 'certificate: "(shared|platform)"' "$DIR" --include=Android.bp && fail "certificate"; ok "default certificate"

# Module names (soong_config_* declarations are file-local, not modules).
modnames() { find "$1" -name Android.bp -exec awk '/^[a-z_]+ \{/{t=$1} /^    name: "/{ if (t !~ /^soong_config/) { gsub(/.*name: "|".*/,""); print } }' {} + | sort -u; }
ours="$(modnames "$DIR")"
theirs="$(modnames "$ROOT/packages/apps/Launcher3")"
dup="$(comm -12 <(echo "$ours") <(echo "$theirs"))"
[ -z "$dup" ] || fail "module names clash with packages/apps/Launcher3: $dup"; ok "no module name clashes"

# The terminal uses a loopback socket. Manifest merging grants INTERNET to the entire APK.
network_manifests="$(grep -rlF 'android.permission.INTERNET' "$DIR" --include='AndroidManifest*.xml')"
[ "$network_manifests" = "$DIR/kaeru-terminal/AndroidManifest.xml" ] || fail "Unexpected network declarations: $network_manifests"
ok "INTERNET declared by kaeru-terminal only (app-wide after merge)"
grep -q 'KaeruLauncher' "$DEV/device.mk" || fail "device.mk KaeruLauncher"
grep -q 'FroggerLauncherOverlay' "$DEV/device.mk" && fail "device.mk still lists FroggerLauncherOverlay"
[ -d "$DEV/overlay/FroggerLauncherOverlay" ] && fail "overlay/FroggerLauncherOverlay still present"; ok "device.mk / overlay removed"

fw="$DEV/overlay/FroggerFrameworkOverlay/res/values/config.xml"
grep -q 'config_recentsComponentName" translatable="false">org.froggerpro.launcher/com.android.quickstep.RecentsActivity<' "$fw" || fail "recents component"
grep -q 'config_secondaryHomePackage" translatable="false">org.froggerpro.launcher<' "$fw" || fail "secondary home"
grep -A2 'config_desktopHomePackageFreeformActivities' "$fw" | grep -q 'com.android.launcher3.settings.SettingsActivity' || fail "desktop freeform list"; ok "framework overlay"
grep -q 'launcher_overlayable_package" translatable="false">org.froggerpro.launcher<' "$DEV/overlay/FroggerSystemUIOverlay/res/values/config.xml" || fail "systemui overlay"; ok "systemui overlay"
for f in org.froggerpro.launcher.xml org.froggerpro.launcher-extra.xml; do
  grep -q 'package="org.froggerpro.launcher"' "$DIR/launcher3/$f" || fail "privapp $f"
done; ok "privapp allowlists"
echo "PASS check-package"
