#!/usr/bin/env bash
# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: GPL-3.0-only
set -euo pipefail

ROOT=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
SCRIPT="$ROOT/frogger-ksunext-manager.sh"

sh -n "$SCRIPT"

tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT

mkdir -p "$tmp/bin" "$tmp/dir"
printf 'fake-ksu-manager-apk\n' > "$tmp/KernelSU_Next.apk"
sha256sum "$tmp/KernelSU_Next.apk" | cut -d' ' -f1 > "$tmp/dir/ksunext-manager.sha256"

# Mock pm: system_ext APKs for ryuheart, files, dolphy, privacyaudit, assistant;
# /data/app spoof for recon (must be refused); non-root camera on system_ext (must be ignored).
cat > "$tmp/bin/pm" <<'EOF'
#!/usr/bin/env bash
case "$1" in
  path)
    case "$2" in
      android) echo "package:/system/framework/framework-res.apk" ;;
      com.rifsxd.ksunext) echo "package:/data/app/com.rifsxd.ksunext/base.apk" ;;
      org.froggerpro.ryuheart) echo "package:/system_ext/app/RyuHeart/RyuHeart.apk" ;;
      org.froggerpro.files) echo "package:/system_ext/app/KaeruFiles/KaeruFiles.apk" ;;
      org.froggerpro.dolphy) echo "package:/system_ext/app/KaeruDolphy/KaeruDolphy.apk" ;;
      org.froggerpro.privacyaudit) echo "package:/system_ext/app/KaeruPrivacyAudit/KaeruPrivacyAudit.apk" ;;
      org.froggerpro.assistant) echo "package:/system_ext/app/KaeruAssistant/KaeruAssistant.apk" ;;
      org.froggerpro.recon) echo "package:/data/app/org.froggerpro.recon/base.apk" ;;
      org.froggerpro.camera) echo "package:/system_ext/app/KaeruCamera/KaeruCamera.apk" ;;
      *) exit 1 ;;
    esac
    ;;
  list)
    pkg="${6:-}"
    case "$pkg" in
      org.froggerpro.ryuheart) echo "package:$pkg uid:10114" ;;
      org.froggerpro.files) echo "package:$pkg uid:10107" ;;
      org.froggerpro.dolphy) echo "package:$pkg uid:10106" ;;
      org.froggerpro.privacyaudit) echo "package:$pkg uid:10110" ;;
      org.froggerpro.assistant) echo "package:$pkg uid:10104" ;;
      org.froggerpro.recon) echo "package:$pkg uid:10112" ;;
    esac
    ;;
esac
EOF
chmod +x "$tmp/bin/pm"

# Mock ksud: reports privacyaudit as already stored (must NOT be overwritten), logs all profile sets.
cat > "$tmp/bin/ksud" <<EOF
#!/usr/bin/env bash
if [[ "\$1 \$2" == "profile get" ]]; then
  if [[ "\$3" == "org.froggerpro.privacyaudit" ]]; then
    echo '{"key":"org.froggerpro.privacyaudit","stored":true,"allow_su":false}'
  else
    echo '{"key":"'"\$3"'","stored":false,"allow_su":false}'
  fi
  exit 0
fi
if [[ "\$1 \$2" == "profile set" ]]; then
  cat >> "$tmp/sets.log"
  echo "---" >> "$tmp/sets.log"
  exit 0
fi
exit 1
EOF
chmod +x "$tmp/bin/ksud"

PATH="$tmp/bin:$PATH" \
  FROGGER_KSUNEXT_APK="$tmp/KernelSU_Next.apk" \
  FROGGER_KSUNEXT_DIR="$tmp/dir" \
  FROGGER_KSUD="$tmp/bin/ksud" \
  sh "$SCRIPT"

for pkg in org.froggerpro.ryuheart org.froggerpro.files org.froggerpro.dolphy org.froggerpro.assistant; do
  grep -q "\"key\": \"$pkg\"" "$tmp/sets.log" || { echo "FAIL: missing grant for $pkg"; exit 1; }
  [[ -f "$tmp/dir/root-granted-$pkg" ]] || { echo "FAIL: missing stamp for $pkg"; exit 1; }
done

# Stored profile (privacyaudit) must be preserved, not overwritten, and stamped.
! grep -q '"key": "org.froggerpro.privacyaudit"' "$tmp/sets.log" || { echo "FAIL: overwrote stored profile"; exit 1; }
[[ -f "$tmp/dir/root-granted-org.froggerpro.privacyaudit" ]] || { echo "FAIL: missing stamp for stored profile"; exit 1; }

# /data/app spoof (recon) must be refused; non-root camera must never be granted.
! grep -q '"key": "org.froggerpro.recon"' "$tmp/sets.log" || { echo "FAIL: granted /data/app package"; exit 1; }
! grep -q '"key": "org.froggerpro.camera"' "$tmp/sets.log" || { echo "FAIL: granted non-root camera"; exit 1; }

# Second boot must be idempotent (zero new profile sets).
before=$(wc -l < "$tmp/sets.log")
PATH="$tmp/bin:$PATH" \
  FROGGER_KSUNEXT_APK="$tmp/KernelSU_Next.apk" \
  FROGGER_KSUNEXT_DIR="$tmp/dir" \
  FROGGER_KSUD="$tmp/bin/ksud" \
  sh "$SCRIPT"
after=$(wc -l < "$tmp/sets.log")
[[ "$before" == "$after" ]] || { echo "FAIL: second boot re-ran grants ($before -> $after)"; exit 1; }

echo "PASS: frogger-ksunext-manager.sh suite default root grants"
