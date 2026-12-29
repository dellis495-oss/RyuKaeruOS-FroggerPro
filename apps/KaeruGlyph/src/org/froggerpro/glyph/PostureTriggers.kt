// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.glyph

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Hardware Posture & Signal Triggers for Nothing Phone (4a) Pro's 13x13 AW20144 Glyph Matrix
 * (137 circular LEDs) and Red Alert LED.
 * Pure Kotlin generators + JSON export compatible with Linux `kaeru-glyph`.
 */
enum class PostureSignal(
    val id: String,
    val label: String,
    val description: String,
    val usesRedLed: Boolean,
) {
    DARK("dark", "Dark Mode", "Stealth emerald-style slow circular breathing pulse", false),
    HARDENED("hardened", "Hardened", "Steady symmetric corner lock perimeter", false),
    RF("rf", "RF Silent", "Ultra-dim minimal center indicator", false),
    IDS_ALERT("ids_alert", "IDS Alert", "Alternating high-contrast alert flash + Red LED", true),
    ROGUE_AP("rogue_ap", "Rogue AP", "Outer radar strobe warning + Red LED", true),
    VOICE_REC("voice_rec", "Voice Rec", "Live audio VU meter bars", false),
}

data class PostureFrame(
    val grid: IntArray,
    val redLedLevel: Int = 0, // 0..255
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PostureFrame) return false
        return redLedLevel == other.redLedLevel && grid.contentEquals(other.grid)
    }

    override fun hashCode(): Int = 31 * grid.contentHashCode() + redLedLevel
}

object PostureTriggers {
    const val GRID_SIZE = 13
    const val GRID_CELLS = GRID_SIZE * GRID_SIZE

    // Mirror of GlyphHalClient.ROW_TRIMS so PostureTriggers remains pure-Kotlin and host-testable.
    val ROW_TRIMS = intArrayOf(4, 2, 1, 1, 0, 0, 0, 0, 0, 1, 1, 2, 4)

    fun isValidCell(row: Int, col: Int): Boolean {
        if (row !in 0 until GRID_SIZE || col !in 0 until GRID_SIZE) return false
        val trim = ROW_TRIMS[row]
        return col in trim until (GRID_SIZE - trim)
    }

    /** Generate a single AW20144 matrix frame for the given posture signal, phase tick, and optional VU level. */
    fun render(signal: PostureSignal, tick: Int = 0, vuLevel: Float = 0f): PostureFrame = when (signal) {
        PostureSignal.DARK -> renderDarkPulse(tick)
        PostureSignal.HARDENED -> renderHardenedCornerLock()
        PostureSignal.RF -> renderRfSilentDim()
        PostureSignal.IDS_ALERT -> renderIdsAlertFlash(tick)
        PostureSignal.ROGUE_AP -> renderRogueApStrobe(tick)
        PostureSignal.VOICE_REC -> renderVoiceVuMeter(vuLevel)
    }

    /** Dark mode: calm slow breathing ring centered at (6, 6). */
    fun renderDarkPulse(tick: Int): PostureFrame {
        val g = IntArray(GRID_CELLS)
        val wave = 0.5 + 0.5 * sin(tick * 0.45)
        val brightness = (36 + wave * 110).roundToInt().coerceIn(0, 255)
        val ringR = 2.6 + wave * 1.4
        for (r in 0 until GRID_SIZE) {
            for (c in 0 until GRID_SIZE) {
                if (!isValidCell(r, c)) continue
                val d = sqrt(((r - 6) * (r - 6) + (c - 6) * (c - 6)).toDouble())
                val delta = abs(d - ringR)
                if (delta < 1.1) {
                    val v = (brightness * (1.0 - delta / 1.1)).roundToInt().coerceIn(0, 255)
                    g[r * GRID_SIZE + c] = v
                }
            }
        }
        return PostureFrame(g, redLedLevel = 0)
    }

    /** Hardened: steady symmetric diagonal corner brackets + crisp center lock dot. */
    fun renderHardenedCornerLock(): PostureFrame {
        val g = IntArray(GRID_CELLS)
        val pts = listOf(
            2 to 3, 2 to 4, 3 to 2, 4 to 2,
            2 to 8, 2 to 9, 3 to 10, 4 to 10,
            10 to 3, 10 to 4, 9 to 2, 8 to 2,
            10 to 8, 10 to 9, 9 to 10, 8 to 10,
            6 to 6,
        )
        for ((r, c) in pts) {
            if (isValidCell(r, c)) g[r * GRID_SIZE + c] = if (r == 6 && c == 6) 220 else 175
        }
        return PostureFrame(g, redLedLevel = 0)
    }

    /** RF silent: ultra-dim minimal cross dot (<= 36 brightness ceiling). */
    fun renderRfSilentDim(): PostureFrame {
        val g = IntArray(GRID_CELLS)
        val dimPts = listOf(6 to 6, 5 to 6, 7 to 6, 6 to 5, 6 to 7)
        for ((r, c) in dimPts) {
            if (isValidCell(r, c)) g[r * GRID_SIZE + c] = if (r == 6 && c == 6) 32 else 14
        }
        return PostureFrame(g, redLedLevel = 0)
    }

    /** IDS alert: high-contrast alternating X strobe + Red LED. */
    fun renderIdsAlertFlash(tick: Int): PostureFrame {
        val g = IntArray(GRID_CELLS)
        val on = (tick % 2) == 0
        if (on) {
            for (r in 0 until GRID_SIZE) {
                for (c in 0 until GRID_SIZE) {
                    if (!isValidCell(r, c)) continue
                    if (abs(r - c) <= 1 || abs(r + c - 12) <= 1) {
                        g[r * GRID_SIZE + c] = 255
                    }
                }
            }
        }
        return PostureFrame(g, redLedLevel = if (on) 255 else 40)
    }

    /** Rogue AP: sweeping quadrant alert flash + Red LED pulse. */
    fun renderRogueApStrobe(tick: Int): PostureFrame {
        val g = IntArray(GRID_CELLS)
        val phase = ((tick % 8) / 8.0) * Math.PI * 2.0
        val tx = cos(phase)
        val ty = sin(phase)
        for (r in 0 until GRID_SIZE) {
            for (c in 0 until GRID_SIZE) {
                if (!isValidCell(r, c)) continue
                val dx = c - 6.0
                val dy = r - 6.0
                val dist = sqrt(dx * dx + dy * dy)
                if (dist >= 2.0 && dist <= 6.2) {
                    val align = (dx * tx + dy * ty) / dist
                    if (align > 0.45) {
                        g[r * GRID_SIZE + c] = (align * 255).roundToInt().coerceIn(0, 255)
                    }
                }
            }
        }
        val red = if (tick % 2 == 0) 240 else 80
        return PostureFrame(g, redLedLevel = red)
    }

    /** Voice rec: live symmetrical horizontal VU meter bars scaling monotonically with [vuLevel] (0..1). */
    fun renderVoiceVuMeter(vuLevel: Float): PostureFrame {
        val g = IntArray(GRID_CELLS)
        val clamped = vuLevel.coerceIn(0f, 1f)
        val activeHalf = (clamped * 5.0f).roundToInt() // 0..5 cols each side of center
        val barRows = intArrayOf(4, 6, 8)
        for (row in barRows) {
            val weight = if (row == 6) 1.0f else 0.72f
            val reach = (activeHalf * weight).roundToInt()
            for (c in (6 - reach)..(6 + reach)) {
                if (isValidCell(row, c)) {
                    val edgeBoost = if (abs(c - 6) == reach && clamped > 0.8f) 255 else 190
                    g[row * GRID_SIZE + c] = edgeBoost
                }
            }
        }
        if (isValidCell(6, 6)) g[6 * GRID_SIZE + 6] = maxOf(g[6 * GRID_SIZE + 6], 64)
        return PostureFrame(g, redLedLevel = 0)
    }

    /** Export posture trigger mappings as JSON compatible with Linux `kaeru-glyph`. */
    fun exportConfigJson(enabled: Map<PostureSignal, Boolean> = PostureSignal.entries.associateWith { true }): String = buildString {
        append("{\n  \"version\": 1,\n  \"grid_size\": ").append(GRID_SIZE).append(",\n  \"triggers\": [\n")
        PostureSignal.entries.forEachIndexed { i, sig ->
            val on = enabled[sig] ?: true
            append("    {\"id\": \"").append(sig.id)
            append("\", \"label\": \"").append(sig.label)
            append("\", \"enabled\": ").append(on)
            append(", \"red_led\": ").append(sig.usesRedLed).append("}")
            if (i < PostureSignal.entries.lastIndex) append(",")
            append("\n")
        }
        append("  ]\n}")
    }
}
