/*
 * SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
 * SPDX-License-Identifier: GPL-3.0-only
 * Persistent preferences & 3 custom 13x13 pixel art slots for KaeruGlyph.
 */
package org.froggerpro.glyph

import android.content.Context
import android.content.SharedPreferences
import java.util.Calendar

data class StudioSlot(
    val frames: List<IntArray>,
    val fps: Float,
)

object GlyphPrefs {
    private const val PREF_FILE = "kaeru_glyph_prefs"

    private const val KEY_ENABLED = "master_enabled"
    private const val KEY_BRIGHTNESS = "master_brightness" // 0.1f..1.0f
    private const val KEY_FLIP_TO_GLYPH = "flip_to_glyph"
    private const val KEY_FLIP_PRESET = "flip_preset"
    private const val KEY_CHARGING_RING = "charging_ring"
    private const val KEY_SECURITY_CUES = "security_cues"
    private const val KEY_CALL_PRESET = "call_preset"
    private const val KEY_NOTIF_PRESET = "notif_preset"
    private const val KEY_ALWAYS_ON_PRESET = "always_on_preset" // "" = off
    private const val KEY_QUIET_ENABLED = "quiet_hours_enabled"
    private const val KEY_QUIET_START_HOUR = "quiet_start_hour"
    private const val KEY_QUIET_END_HOUR = "quiet_end_hour"
    private const val KEY_QUIET_ACTION = "quiet_hours_action"
    private const val KEY_APP_CUE_RULES = "app_cue_rules"
    private const val KEY_MARQUEE_TEXT = "marquee_text"
    private const val KEY_MARQUEE_SPEED = "marquee_speed"
    private const val KEY_METRONOME_BPM = "metronome_bpm"

    private fun sp(ctx: Context): SharedPreferences =
        ctx.applicationContext.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)

    fun isMasterEnabled(ctx: Context): Boolean = sp(ctx).getBoolean(KEY_ENABLED, true)
    fun setMasterEnabled(ctx: Context, v: Boolean) = sp(ctx).edit().putBoolean(KEY_ENABLED, v).apply()

    fun getBrightness(ctx: Context): Float = sp(ctx).getFloat(KEY_BRIGHTNESS, 0.55f).coerceIn(0.1f, 1.0f)
    fun setBrightness(ctx: Context, v: Float) = sp(ctx).edit().putFloat(KEY_BRIGHTNESS, v.coerceIn(0.1f, 1.0f)).apply()

    fun isFlipToGlyph(ctx: Context): Boolean = sp(ctx).getBoolean(KEY_FLIP_TO_GLYPH, true)
    fun setFlipToGlyph(ctx: Context, v: Boolean) = sp(ctx).edit().putBoolean(KEY_FLIP_TO_GLYPH, v).apply()

    fun getFlipPresetId(ctx: Context): String = sp(ctx).getString(KEY_FLIP_PRESET, GlyphPreset.FROG.id) ?: GlyphPreset.FROG.id
    fun setFlipPresetId(ctx: Context, id: String) = sp(ctx).edit().putString(KEY_FLIP_PRESET, id).apply()

    fun isChargingRing(ctx: Context): Boolean = sp(ctx).getBoolean(KEY_CHARGING_RING, true)
    fun setChargingRing(ctx: Context, v: Boolean) = sp(ctx).edit().putBoolean(KEY_CHARGING_RING, v).apply()

    fun isSecurityCues(ctx: Context): Boolean = sp(ctx).getBoolean(KEY_SECURITY_CUES, true)
    fun setSecurityCues(ctx: Context, v: Boolean) = sp(ctx).edit().putBoolean(KEY_SECURITY_CUES, v).apply()

    fun getCallPresetId(ctx: Context): String = sp(ctx).getString(KEY_CALL_PRESET, GlyphPreset.CALL_WAVE.id) ?: GlyphPreset.CALL_WAVE.id
    fun setCallPresetId(ctx: Context, id: String) = sp(ctx).edit().putString(KEY_CALL_PRESET, id).apply()

    fun getNotifPresetId(ctx: Context): String = sp(ctx).getString(KEY_NOTIF_PRESET, GlyphPreset.FROG.id) ?: GlyphPreset.FROG.id
    fun setNotifPresetId(ctx: Context, id: String) = sp(ctx).edit().putString(KEY_NOTIF_PRESET, id).apply()

    fun getAlwaysOnPresetId(ctx: Context): String = sp(ctx).getString(KEY_ALWAYS_ON_PRESET, "") ?: ""
    fun setAlwaysOnPresetId(ctx: Context, id: String) = sp(ctx).edit().putString(KEY_ALWAYS_ON_PRESET, id).apply()

    fun loadCustomSlot(ctx: Context, slotIndex: Int): IntArray {
        val raw = sp(ctx).getString("custom_slot_$slotIndex", null)
        if (raw.isNullOrEmpty()) {
            return if (slotIndex == 0) GlyphArtLibrary.FROG_OPEN.copyOf() else IntArray(GlyphHalClient.GRID_CELLS)
        }
        val parts = raw.split(",")
        val out = IntArray(GlyphHalClient.GRID_CELLS)
        for (i in 0 until minOf(out.size, parts.size)) {
            out[i] = parts[i].toIntOrNull()?.coerceIn(0, 255) ?: 0
        }
        return out
    }

    fun saveCustomSlot(ctx: Context, slotIndex: Int, grid: IntArray) {
        val csv = grid.joinToString(",") { it.coerceIn(0, 255).toString() }
        sp(ctx).edit().putString("custom_slot_$slotIndex", csv).apply()
    }

    // The selected still remains compatible with the existing live preset reader.
    fun saveStudio(ctx: Context, slot: Int, frames: List<IntArray>, active: Int, fps: Float) {
        require(slot in 0..2 && frames.size in 1..8 && active in frames.indices)
        val rows = frames.map { frame ->
            require(frame.size == GlyphHalClient.GRID_CELLS)
            frame.joinToString(",") { it.coerceIn(0, 255).toString() }
        }
        sp(ctx).edit().putString("custom_slot_$slot", rows[active])
            .putString("studio_$slot", rows.joinToString(";"))
            .putFloat("studio_fps_$slot", fps.coerceIn(2f, 12f)).apply()
    }

    fun studioFps(ctx: Context, slot: Int) = sp(ctx).getFloat("studio_fps_$slot", 5f).coerceIn(2f, 12f)

    fun loadStudio(ctx: Context, slot: Int): List<IntArray> {
        val raw = sp(ctx).getString("studio_$slot", null)
        if (!raw.isNullOrBlank() && raw.length <= 8 * GlyphHalClient.GRID_CELLS * 4) {
            val frames = raw.split(';').map { row ->
                row.split(',').map { it.toIntOrNull()?.coerceIn(0, 255) ?: 0 }.toIntArray()
            }
            if (frames.size in 1..8 && frames.all { it.size == GlyphHalClient.GRID_CELLS }) return frames
        }
        return listOf(loadCustomSlot(ctx, slot))
    }

    fun loadAllCustomSlots(ctx: Context): Array<IntArray> =
        Array(3) { i -> loadCustomSlot(ctx, i) }

    fun loadAllStudioSlots(ctx: Context): Array<StudioSlot> =
        Array(3) { i -> StudioSlot(loadStudio(ctx, i), studioFps(ctx, i)) }

    // Quiet Hours / Bedtime Schedule
    fun isQuietHoursEnabled(ctx: Context): Boolean = sp(ctx).getBoolean(KEY_QUIET_ENABLED, false)
    fun setQuietHoursEnabled(ctx: Context, v: Boolean) = sp(ctx).edit().putBoolean(KEY_QUIET_ENABLED, v).apply()

    fun getQuietStartHour(ctx: Context): Int = sp(ctx).getInt(KEY_QUIET_START_HOUR, 22).coerceIn(0, 23)
    fun setQuietStartHour(ctx: Context, hour: Int) = sp(ctx).edit().putInt(KEY_QUIET_START_HOUR, hour.coerceIn(0, 23)).apply()

    fun getQuietEndHour(ctx: Context): Int = sp(ctx).getInt(KEY_QUIET_END_HOUR, 7).coerceIn(0, 23)
    fun setQuietEndHour(ctx: Context, hour: Int) = sp(ctx).edit().putInt(KEY_QUIET_END_HOUR, hour.coerceIn(0, 23)).apply()

    fun getQuietAction(ctx: Context): QuietHoursAction =
        QuietHoursAction.fromId(sp(ctx).getString(KEY_QUIET_ACTION, QuietHoursAction.MUTE.id))

    fun setQuietAction(ctx: Context, action: QuietHoursAction) =
        sp(ctx).edit().putString(KEY_QUIET_ACTION, action.id).apply()

    fun isQuietHoursNow(ctx: Context, hourOfDay: Int = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)): Boolean {
        if (!isQuietHoursEnabled(ctx)) return false
        return GlyphMatrixTools.isWithinQuietHours(hourOfDay, getQuietStartHour(ctx), getQuietEndHour(ctx))
    }

    // Per-App Notification Cue Rules
    fun getAppCueRules(ctx: Context): List<AppCueRule> =
        GlyphMatrixTools.deserializeAppRules(sp(ctx).getString(KEY_APP_CUE_RULES, null))

    fun setAppCueRules(ctx: Context, rules: List<AppCueRule>) =
        sp(ctx).edit().putString(KEY_APP_CUE_RULES, GlyphMatrixTools.serializeAppRules(rules)).apply()

    fun upsertAppCueRule(ctx: Context, rule: AppCueRule): List<AppCueRule> {
        val pkg = rule.packageName.trim()
        if (pkg.isEmpty()) return getAppCueRules(ctx)
        val next = getAppCueRules(ctx)
            .filterNot { it.packageName.equals(pkg, ignoreCase = true) } +
            rule.copy(packageName = pkg)
        setAppCueRules(ctx, next)
        return next
    }

    fun removeAppCueRule(ctx: Context, packageName: String): List<AppCueRule> {
        val next = getAppCueRules(ctx).filterNot { it.packageName.equals(packageName.trim(), ignoreCase = true) }
        setAppCueRules(ctx, next)
        return next
    }

    // Utility Mode Preferences
    fun getMarqueeText(ctx: Context): String = sp(ctx).getString(KEY_MARQUEE_TEXT, "KAERU") ?: "KAERU"
    fun setMarqueeText(ctx: Context, text: String) = sp(ctx).edit().putString(KEY_MARQUEE_TEXT, text.take(32)).apply()

    fun getMarqueeSpeed(ctx: Context): MarqueeSpeed {
        val raw = sp(ctx).getString(KEY_MARQUEE_SPEED, MarqueeSpeed.NORMAL.name)
        return MarqueeSpeed.entries.find { it.name == raw } ?: MarqueeSpeed.NORMAL
    }
    fun setMarqueeSpeed(ctx: Context, speed: MarqueeSpeed) = sp(ctx).edit().putString(KEY_MARQUEE_SPEED, speed.name).apply()

    fun getMetronomeBpm(ctx: Context): Int = sp(ctx).getInt(KEY_METRONOME_BPM, 120).coerceIn(40, 180)
    fun setMetronomeBpm(ctx: Context, bpm: Int) = sp(ctx).edit().putInt(KEY_METRONOME_BPM, bpm.coerceIn(40, 180)).apply()
}
