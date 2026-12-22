#!/bin/bash
# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: GPL-3.0-only
# Static check of the RyuHeart launcher bridge manifest/provider wiring (no build needed).
set -u
cd "$(dirname "$0")/.."
M=AndroidManifest.xml; S=src/org/froggerpro/ryuheart; fail=0
chk() { if eval "$2"; then echo "ok   $1"; else echo "FAIL $1"; fail=1; fi; }
blk() { awk -v pat="$1" '/<(activity|activity-alias|provider)$/ {b=""; on=1} on {b=b $0 "\n"} on && /\/>/ {if (b ~ pat) print b; on=0}' $M; }
PERM='android:permission="org.froggerpro.permission.KAERU_BRIDGE"'
chk "KaeruBridgeActivity exported+permission" "blk 'name=\".KaeruBridgeActivity\"' | grep -q 'exported=\"true\"' && blk 'name=\".KaeruBridgeActivity\"' | grep -q '$PERM'"
chk "alias KeyboardBridgeActivity -> KaeruBridgeActivity w/ permission" "blk 'activity-alias' | grep -q 'targetActivity=\".KaeruBridgeActivity\"' && blk 'activity-alias' | grep -q '$PERM'"
chk "StatusProvider authority/exported/permission" "blk 'name=\".StatusProvider\"' | grep -q 'authorities=\"org.froggerpro.ryuheart.status\"' && blk 'name=\".StatusProvider\"' | grep -q 'exported=\"true\"' && blk 'name=\".StatusProvider\"' | grep -Eq '(readPermission|permission)=\"org.froggerpro.permission.KAERU_BRIDGE\"'"
chk "no stale KeyboardBridge.kt" "[ ! -e $S/KeyboardBridge.kt ] && [ -e $S/KaeruBridge.kt ]"
chk "StatusProvider insert/update/delete throw" "[ \$(grep -c 'UnsupportedOperationException' $S/StatusProvider.kt) -ge 3 ]"
chk "ACTION_TOOL + toolIntent + internal favoriteIntent" "grep -q 'ACTION_TOOL = ' $S/Launch.kt && grep -q 'fun toolIntent' $S/Launch.kt && grep -q 'internal fun favoriteIntent' $S/Launch.kt"
chk "handleIntent validates token for ACTION_TOOL" "grep -A2 'Launch.ACTION_TOOL ->' $S/AppModel.kt | grep -q 'Launch.trusted'"
chk "test names exist" "grep -q 'fun shouldRun' $S/KaeruBridge.kt && grep -q 'fun cursorFor' $S/StatusProvider.kt && grep -q 'fun toolIntent' $S/Launch.kt"
exit $fail
