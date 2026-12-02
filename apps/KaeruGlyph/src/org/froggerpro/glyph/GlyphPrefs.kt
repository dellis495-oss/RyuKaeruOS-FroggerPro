/*
 * SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
 * SPDX-License-Identifier: GPL-3.0-only
 * Persistent preferences & 3 custom 13x13 pixel art slots for KaeruGlyph.
 */
package org.froggerpro.glyph

import android.content.Context
import android.content.SharedPreferences

object GlyphPrefs {
    private const val PREF_FILE = "kaeru_glyph_prefs"

    private const val KEY_ENABLED = "master_enabled"
    private const val KEY_BRIGHTNESS = "master_brightness" // 0.1f..1.0f
    private const val KEY_FLIP_TO_GLYPH = "flip_to_glyph"
    private const val KEY_CHARGING_RING = "charging_ring"
    private const val KEY_SECURITY_CUES = "security_cues"
    private const val KEY_CALL_PRESET = "call_preset"
    private const val KEY_NOTIF_PRESET = "notif_preset"
    private const val KEY_ALWAYS_ON_PRESET = "always_on_preset" // "" = off

    private fun sp(ctx: Context): SharedPreferences =
        ctx.applicationContext.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)

    fun isMasterEnabled(ctx: Context): Boolean = sp(ctx).getBoolean(KEY_ENABLED, true)
    fun setMasterEnabled(ctx: Context, v: Boolean) = sp(ctx).edit().putBoolean(KEY_ENABLED, v).apply()

    fun getBrightness(ctx: Context): Float = sp(ctx).getFloat(KEY_BRIGHTNESS, 0.55f).coerceIn(0.1f, 1.0f)
    fun setBrightness(ctx: Context, v: Float) = sp(ctx).edit().putFloat(KEY_BRIGHTNESS, v.coerceIn(0.1f, 1.0f)).apply()

    fun isFlipToGlyph(ctx: Context): Boolean = sp(ctx).getBoolean(KEY_FLIP_TO_GLYPH, true)
    fun setFlipToGlyph(ctx: Context, v: Boolean) = sp(ctx).edit().putBoolean(KEY_FLIP_TO_GLYPH, v).apply()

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

    fun loadAllCustomSlots(ctx: Context): Array<IntArray> =
        Array(3) { i -> loadCustomSlot(ctx, i) }
}
