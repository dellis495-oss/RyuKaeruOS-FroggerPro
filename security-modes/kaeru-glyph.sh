#!/system/bin/sh
# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: GPL-3.0-only
# Ryū KaeruOS Nothing Glyph Matrix hardware security indicator (/system_ext/bin/kaeru-glyph).
#
# Drives /sys/class/leds/matrix-leds/* (Nothing Phone 4a Pro 13x13 Glyph Matrix) to emit
# brief, low-brightness physical hardware cues on security posture changes or warnings.
# Opt-in via /data/local/kaeru/glyph_cues (default: 1 on FroggerPro).
#
# Usage (as root):
#   kaeru-glyph status
#   kaeru-glyph enable | disable
#   kaeru-glyph cue <ops|dark|hardened|lab|rf|warn|burn|clear>

STATE_DIR="/data/local/kaeru"
FLAG="$STATE_DIR/glyph_cues"
LED_DIR="/sys/class/leds/matrix-leds"

log() { echo "[kaeru-glyph] $*"; }
die() { echo "[kaeru-glyph] ERROR: $*" >&2; exit 1; }

enabled() {
    [ -f "$FLAG" ] || return 0
    [ "$(cat "$FLAG" 2>/dev/null)" != "0" ]
}

pulse_all() {
    count="$1"; on_ms="$2"; off_ms="$3"; level="${4:-15}"
    [ -w "$LED_DIR/all_white_brightness" ] || return 0
    i=0
    while [ "$i" -lt "$count" ]; do
        echo "$level" > "$LED_DIR/all_white_brightness" 2>/dev/null || return 0
        sleep "$on_ms"
        echo 0 > "$LED_DIR/all_white_brightness" 2>/dev/null || true
        i=$((i + 1))
        [ "$i" -lt "$count" ] && sleep "$off_ms"
    done
}

emit_cue() {
    cue="$1"
    # Always allow `clear` even after disabling cues so LEDs actually turn off.
    if [ "$cue" != "clear" ]; then
        enabled || return 0
    fi
    # Preferred Enforcing-SELinux path: dispatch to KaeruGlyph (IMatrixLeds + IRedLed HAL).
    if command -v am >/dev/null 2>&1; then
        if [ "$cue" = "clear" ]; then
            am broadcast -a org.froggerpro.glyph.ACTION_CLEAR \
                -n org.froggerpro.glyph/.GlyphCueReceiver >/dev/null 2>&1 && return 0
        else
            am broadcast -a org.froggerpro.glyph.ACTION_CUE \
                --es cue "$cue" \
                -n org.froggerpro.glyph/.GlyphCueReceiver >/dev/null 2>&1 && return 0
        fi
    fi
    # Fallback direct sysfs path (early boot / permissive only).
    [ -d "$LED_DIR" ] || return 0
    case "$cue" in
        ops)      pulse_all 1 0.12 0.1 12 ;;
        hardened) pulse_all 2 0.12 0.1 14 ;;
        dark)     pulse_all 1 0.35 0.1 8 ;;
        lab)      pulse_all 2 0.08 0.08 12 ;;
        rf)       pulse_all 3 0.08 0.08 10 ;;
        warn)     pulse_all 3 0.15 0.12 20 ;;
        burn)     pulse_all 4 0.10 0.08 25 ;;
        frog)     pulse_all 1 0.25 0.1 16 ;;
        clear)    [ -w "$LED_DIR/all_white_brightness" ] && echo 0 > "$LED_DIR/all_white_brightness" 2>/dev/null || true ;;
        *)        die "unknown cue '$cue'" ;;
    esac
}

[ "$(id -u)" = 0 ] || die "run as root"

cmd="${1:-status}"
shift || true
case "$cmd" in
    status)
        en=1; enabled || en=0
        hw=0; [ -d "$LED_DIR" ] && hw=1
        echo "glyph_cues_enabled=$en"
        echo "glyph_hw_present=$hw"
        ;;
    enable)
        mkdir -p "$STATE_DIR"
        echo 1 > "$FLAG"
        log "Glyph hardware security cues ENABLED."
        ;;
    disable)
        mkdir -p "$STATE_DIR"
        emit_cue clear
        echo 0 > "$FLAG"
        log "Glyph hardware security cues DISABLED."
        ;;
    cue)
        # Run broadcast synchronously (fast; avoids oneshot cgroup kill before delivery).
        # Sysfs pulse fallback is only hit on early boot when `am` is unavailable.
        emit_cue "${1:-ops}" >/dev/null 2>&1 || true
        ;;
    *)
        die "usage: kaeru-glyph <status|enable|disable|cue <ops|dark|hardened|lab|rf|warn|burn|clear>>"
        ;;
esac
