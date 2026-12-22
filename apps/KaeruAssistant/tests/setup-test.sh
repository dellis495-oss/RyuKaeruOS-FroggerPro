#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-only
# Phone test for assets/kaeru-ai-setup.sh: pushes it with the chroot scripts and runs it in the
# Alpine chroot (busybox adduser/addgroup) as chroot root through ba-enter.sh, with
# KAERU_AI_SKIP_INSTALL=1 so nothing is downloaded. Runs on the host; the phone needs root and
# an installed Alpine chroot. Only Alpine is touched, never BlackArch or Kali.
#   sh apps/KaeruAssistant/tests/setup-test.sh
# Needs kaeru-chroot-exec in the ROM (/system_ext/bin) or a built one: set BA_EXEC_LOCAL to push
# a helper from the host. Override ADB_SERIAL if needed.

SERIAL="${ADB_SERIAL:-003383663003343}"
HERE=$(cd "$(dirname "$0")/.." && pwd -P)
FP=$(cd "$HERE/../.." && pwd -P)
D=/data/local/tmp/kaeru-ai-setup-test
A=/data/local/chroots/alpine
FAILED=0
adb_su() { printf '%s\n' "$1" | adb -s "$SERIAL" shell su -c sh; }
pass() { echo "PASS $1"; }
fail() { echo "FAIL $1: $2"; FAILED=1; }
# check NAME EXPECTED ACTUAL
check() { if [ "$3" = "$2" ]; then pass "$1"; else fail "$1" "expected '$2', got '$3'"; fi; }

# reset: remove everything the script creates, so every run starts from nothing.
reset() {
    adb_su "rm -rf $A/var/lib/kaeru-ai $A/opt/kaeru-ai
        sed -i '/^kaeru-ai:/d;/^aid_inet:/d' $A/etc/passwd $A/etc/group $A/etc/shadow 2>/dev/null; true" >/dev/null 2>&1
}
cleanup() {
    reset
    adb_su "CHROOT=alpine sh $D/ba-umount.sh; rm -rf $D" >/dev/null 2>&1
}
trap cleanup EXIT

command -v adb >/dev/null || { echo "FAIL no adb"; exit 1; }
adb_su "mkdir -p $D" || { echo "FAIL no root on $SERIAL"; exit 1; }
for f in ba-common.sh ba-enter.sh ba-mount.sh ba-umount.sh; do
    adb -s "$SERIAL" push "$FP/chroots/$f" "$D/$f" >/dev/null || { echo "FAIL push $f"; exit 1; }
done
adb -s "$SERIAL" push "$HERE/assets/kaeru-ai-setup.sh" "$D/kaeru-ai-setup.sh" >/dev/null \
    || { echo "FAIL push kaeru-ai-setup.sh (missing script)"; exit 1; }
EXEC=/system_ext/bin/kaeru-chroot-exec
if [ -n "${BA_EXEC_LOCAL:-}" ]; then
    adb -s "$SERIAL" push "$BA_EXEC_LOCAL" "$D/kaeru-chroot-exec" >/dev/null || { echo "FAIL push helper"; exit 1; }
    EXEC=$D/kaeru-chroot-exec
fi
adb_su "chmod 0755 $D/*.sh; [ -f $D/kaeru-chroot-exec ] && chmod 0755 $D/kaeru-chroot-exec; true" >/dev/null
reset

# in_alpine CMD...: run CMD as chroot root through ba-enter.sh; prints its output, then rc=N.
in_alpine() {
    adb_su "CHROOT=alpine BA_EXEC=$EXEC sh $D/ba-enter.sh $* 2>&1; echo rc=\$?" | tr -d '\r'
}
# setup ARG: run the script (copied into the chroot first) with SKIP_INSTALL set.
setup() {
    adb_su "cp $D/kaeru-ai-setup.sh $A/tmp/kaeru-ai-setup.sh; chmod 0755 $A/tmp/kaeru-ai-setup.sh" >/dev/null
    in_alpine "/usr/bin/env KAERU_AI_SKIP_INSTALL=1 /bin/sh /tmp/kaeru-ai-setup.sh $1"
}
# snapshot: accounts and the whole tree (owner, mode, path), as seen from outside.
snapshot() {
    adb_su "cat $A/etc/passwd $A/etc/group; find $A/var/lib/kaeru-ai $A/opt/kaeru-ai -exec stat -c '%u:%g %a %n' {} + | sort" | tr -d '\r'
}

# --- first install ---------------------------------------------------------------------------
out=$(setup install)
check install_rc "rc=0" "$(echo "$out" | tail -1)"
H=$A/var/lib/kaeru-ai
st() { adb_su "stat -c '%u %a' $1" | tr -d '\r'; }
check admin_home "0 700" "$(st $H/admin)"
check admin_work "0 700" "$(st $H/admin/work)"
check operator_home "2990 700" "$(st $H/operator)"
check operator_work "2990 700" "$(st $H/operator/work)"
check observer_home "2990 700" "$(st $H/observer)"
check observer_work "2990 700" "$(st $H/observer/work)"
check opt_root "0 755" "$(st $A/opt/kaeru-ai)"
check bin_dir "0 755" "$(st $A/opt/kaeru-ai/bin)"

ids=$(in_alpine /usr/bin/id kaeru-ai)
case "$ids" in *"uid=2990"*) pass id_uid ;; *) fail id_uid "$ids" ;; esac
case "$ids" in *"gid=2990"*) pass id_gid ;; *) fail id_gid "$ids" ;; esac
case "$ids" in *"3003"*) pass id_inet_group ;; *) fail id_inet_group "$ids" ;; esac
shell=$(adb_su "awk -F: '\$1==\"kaeru-ai\"{print \$7}' $A/etc/passwd" | tr -d '\r')
case "$shell" in */nologin|*/false) pass no_login_shell ;; *) fail no_login_shell "shell=$shell" ;; esac

# --- idempotent ------------------------------------------------------------------------------
before=$(snapshot)
out=$(setup install)
check second_install_rc "rc=0" "$(echo "$out" | tail -1)"
after=$(snapshot)
if [ "$before" = "$after" ]; then pass second_install_changes_nothing; else fail second_install_changes_nothing "tree or accounts differ"; fi

# --- check -----------------------------------------------------------------------------------
out=$(setup check)
case "$out" in *"user=ok"*) pass check_user_ok ;; *) fail check_user_ok "$out" ;; esac
case "$out" in *"homes=ok"*) pass check_homes_ok ;; *) fail check_homes_ok "$out" ;; esac
case "$out" in *"engine=missing"*) pass check_engine_missing ;; *) fail check_engine_missing "$out" ;; esac
check check_rc_nonzero_without_engine "rc=1" "$(echo "$out" | tail -1)"

# A damaged home is named, not just flagged.
adb_su "chmod 0755 $H/operator" >/dev/null
out=$(setup check)
case "$out" in *"homes=bad:/var/lib/kaeru-ai/operator"*) pass check_names_bad_home ;; *) fail check_names_bad_home "$out" ;; esac
# install repairs it.
setup install >/dev/null
check repaired_operator_home "2990 700" "$(st $H/operator)"

# Symlink attack: uid 2990 owns its HOME, so it can swap work/ for a link to a root-owned
# DIRECTORY (a file target would hide the bug: mkdir -p fails on it before any chown). Root's
# install must not follow the link: the victim keeps owner and mode.
V=$A/var/lib/kaeru-ai-victim
adb_su "rm -rf $V; mkdir $V; chown 0:0 $V; chmod 0755 $V; rm -rf $H/operator/work; ln -s /var/lib/kaeru-ai-victim $H/operator/work; chown -h 2990:2990 $H/operator/work" >/dev/null
check victim_planted "0 755" "$(st $V)"
out=$(setup install)
rc=$(echo "$out" | tail -1)
case "$rc" in rc=0|rc=1) pass symlink_install_exits_cleanly ;; *) fail symlink_install_exits_cleanly "$out" ;; esac
check symlink_target_untouched "0 755" "$(st $V)"
adb_su "rm -rf $V" >/dev/null
# The link itself is repaired: work/ is a real directory again.
check symlink_work_repaired "2990 700" "$(st $H/operator/work)"
case "$(adb_su "[ -L $H/operator/work ] && echo link || echo dir" | tr -d '\r')" in dir) pass work_not_symlink ;; *) fail work_not_symlink "still a link" ;; esac
out=$(setup check)
case "$out" in *"homes=ok"*) pass check_homes_ok_after_repair ;; *) fail check_homes_ok_after_repair "$out" ;; esac

# Unknown argument is a usage error.
check usage_rc "rc=2" "$(setup bogus | tail -1)"

[ "$FAILED" = 0 ] && echo "ALL PASS" || echo "SOME FAILED"
exit "$FAILED"
