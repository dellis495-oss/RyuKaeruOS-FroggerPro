#!/system/bin/sh
# SPDX-License-Identifier: Apache-2.0
# Boost CPU frequency policies and recovery UI priority in AERA recovery so
# software-rendered 1260x2800 LVGL UI and OTA decompression run smoothly.

# Ensure all cores are online.
for c in /sys/devices/system/cpu/cpu[0-9]*/online; do
    [ -w "$c" ] && echo 1 > "$c" 2>/dev/null || true
done

# Put all cpufreq clusters on performance governor (compiled in via CONFIG_CPU_FREQ_GOV_PERFORMANCE=y).
for p in /sys/devices/system/cpu/cpufreq/policy*; do
    [ -d "$p" ] || continue
    if [ -w "$p/scaling_governor" ]; then
        echo performance > "$p/scaling_governor" 2>/dev/null || true
    fi
    if [ -r "$p/cpuinfo_max_freq" ] && [ -w "$p/scaling_max_freq" ]; then
        maxf=$(cat "$p/cpuinfo_max_freq" 2>/dev/null)
        [ -n "$maxf" ] && echo "$maxf" > "$p/scaling_max_freq" 2>/dev/null || true
    fi
done

# Boost Qualcomm WALT scheduler if active.
[ -w /proc/sys/walt/sched_boost ] && echo 1 > /proc/sys/walt/sched_boost 2>/dev/null || true

# Give the recovery UI process higher scheduling priority.
for pid in $(pidof recovery 2>/dev/null); do
    renice -n -10 "$pid" 2>/dev/null || true
done

exit 0
