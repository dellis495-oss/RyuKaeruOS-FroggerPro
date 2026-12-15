/*
 * SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
 * SPDX-License-Identifier: GPL-3.0-only
 * Ryū KaeruOS 13x13 Circular Glyph Matrix Pixel Art & Procedural Animations.
 */
package org.froggerpro.glyph

import java.util.Calendar
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

enum class GlyphPreset(
    val id: String,
    val title: String,
    val subtitle: String,
    val animated: Boolean = true,
) {
    FROG("frog", "Pixel Frog", "Ryū Kaeru blinking mascot", true),
    DRAGON_RING("dragon_ring", "Dragon Ring", "Orbiting circular halo", true),
    RF_RADAR("rf_radar", "RF Radar", "360° wireless sweep", true),
    SHIELD("shield", "Hardened", "Security shield check", false),
    DARK_EYE("dark_eye", "Dark Mode", "Stealth iris pulse", true),
    TOR_ONION("tor_onion", "Tor Onion", "Concentric circuit waves", true),
    VAULT("vault", "Vault Lock", "Encrypted vault padlock", false),
    ALERT("alert", "Red Alert", "Hazard triangle + Red LED", true),
    CLOCK("clock", "Matrix Clock", "Live HH:MM digits", true),
    BATTERY("battery", "Battery Ring", "Live charge progress arc", true),
    CALL_WAVE("call_wave", "Call Wave", "Ringing concentric pulse", true),
    TORCH("torch", "Matrix Torch", "Full 137-LED fill light", false),
    CUSTOM_1("custom_1", "Custom 1", "Studio saved slot 1", true),
    CUSTOM_2("custom_2", "Custom 2", "Studio saved slot 2", true),
    CUSTOM_3("custom_3", "Custom 3", "Studio saved slot 3", true);

    val customSlotIndex: Int?
        get() = when (this) {
            CUSTOM_1 -> 0
            CUSTOM_2 -> 1
            CUSTOM_3 -> 2
            else -> null
        }
}

object GlyphArtLibrary {

    private const val N = GlyphHalClient.GRID_SIZE

    /** Parse 13 lines of 13 chars: '.'=0, ':'=64, '+'=140, '#'=255 */
    fun fromAscii(lines: List<String>): IntArray {
        val g = IntArray(GlyphHalClient.GRID_CELLS)
        for (r in 0 until minOf(N, lines.size)) {
            val row = lines[r]
            for (c in 0 until minOf(N, row.length)) {
                if (!GlyphHalClient.isValidCell(r, c)) continue
                g[r * N + c] = when (row[c]) {
                    '#' -> 255
                    '+' -> 150
                    ':' -> 70
                    else -> 0
                }
            }
        }
        return g
    }

    // Iconic Ryū KaeruOS dot-matrix Frog face (eyes open)
    val FROG_OPEN: IntArray = fromAscii(
        listOf(
            ".............",
            "...##...##...",
            "..####.####..",
            "..#.#####.#..",
            "..#########..",
            ".###########.",
            ".##.#####.##.",
            ".###########.",
            ".#.#.....#.#.",
            "..#########..",
            "...#######...",
            ".............",
            ".............",
        )
    )

    // Blinking frame (eyelids half closed)
    val FROG_HALF_BLINK: IntArray = fromAscii(
        listOf(
            ".............",
            "...++...++...",
            "..####.####..",
            "..#########..",
            "..#########..",
            ".###########.",
            ".##.#####.##.",
            ".###########.",
            ".#.#.....#.#.",
            "..#########..",
            "...#######...",
            ".............",
            ".............",
        )
    )

    // Blinking frame (eyes closed)
    val FROG_CLOSED: IntArray = fromAscii(
        listOf(
            ".............",
            ".............",
            "..+++...+++..",
            "..#########..",
            "..#########..",
            ".###########.",
            ".##.#####.##.",
            ".###########.",
            ".#.#.....#.#.",
            "..#########..",
            "...#######...",
            ".............",
            ".............",
        )
    )

    val SHIELD_ART: IntArray = fromAscii(
        listOf(
            "......#......",
            "...#######...",
            "..#+++++++#..",
            "..#+.....+#..",
            ".##+....#+#..",
            ".##+...#++#..",
            ".##+..#+++#..",
            ".##+.#.+++#..",
            "..#+#..+++#..",
            "..##+++++##..",
            "...##+++##...",
            "....#####....",
            "......#......",
        )
    )

    val VAULT_ART: IntArray = fromAscii(
        listOf(
            ".............",
            "....#####....",
            "...##...##...",
            "...#.....#...",
            "...#.....#...",
            "..#########..",
            "..###+++###..",
            "..###+#+###..",
            "..###+#+###..",
            "..###+++###..",
            "..#########..",
            ".............",
            ".............",
        )
    )

    val ALERT_ART: IntArray = fromAscii(
        listOf(
            "......#......",
            ".....###.....",
            "....#...#....",
            "....#.#.#....",
            "...#..#..#...",
            "...#..#..#...",
            "..#...#...#..",
            "..#...#...#..",
            ".#....#....#.",
            ".#.........#.",
            ".#....#....#.",
            "..#########..",
            ".............",
        )
    )

    val DARK_EYE_OPEN: IntArray = fromAscii(
        listOf(
            ".............",
            ".............",
            ".............",
            "....#####....",
            "..##+++++##..",
            ".#++..#..++#.",
            ".#+..###..+#.",
            ".#++..#..++#.",
            "..##+++++##..",
            "....#####....",
            ".............",
            ".............",
            ".............",
        )
    )

    val DARK_EYE_SLIT: IntArray = fromAscii(
        listOf(
            ".............",
            ".............",
            ".............",
            ".............",
            "....+++++....",
            "..##..#..##..",
            ".#+++###+++#.",
            "..##..#..##..",
            "....+++++....",
            ".............",
            ".............",
            ".............",
            ".............",
        )
    )

    val TORCH_FULL: IntArray = IntArray(GlyphHalClient.GRID_CELLS) { idx ->
        val r = idx / N
        val c = idx % N
        if (GlyphHalClient.isValidCell(r, c)) 255 else 0
    }

    val EMPTY: IntArray = IntArray(GlyphHalClient.GRID_CELLS)

    // 3x5 pixel font for Matrix Clock
    private val DIGITS_3X5 = arrayOf(
        arrayOf("###", "#.#", "#.#", "#.#", "###"), // 0
        arrayOf(".#.", "##.", ".#.", ".#.", "###"), // 1
        arrayOf("###", "..#", "###", "#..", "###"), // 2
        arrayOf("###", "..#", "###", "..#", "###"), // 3
        arrayOf("#.#", "#.#", "###", "..#", "..#"), // 4
        arrayOf("###", "#..", "###", "..#", "###"), // 5
        arrayOf("###", "#..", "###", "#.#", "###"), // 6
        arrayOf("###", "..#", "..#", ".#.", ".#."), // 7
        arrayOf("###", "#.#", "###", "#.#", "###"), // 8
        arrayOf("###", "#.#", "###", "..#", "###"), // 9
    )

    private fun stampDigit(grid: IntArray, digit: Int, startR: Int, startC: Int, level: Int = 255) {
        val glyph = DIGITS_3X5[digit.coerceIn(0, 9)]
        for (dr in 0 until 5) {
            for (dc in 0 until 3) {
                val r = startR + dr
                val c = startC + dc
                if (glyph[dr][dc] == '#' && GlyphHalClient.isValidCell(r, c)) {
                    grid[r * N + c] = level
                }
            }
        }
    }

    fun renderClockFrame(tick: Int): IntArray {
        val cal = Calendar.getInstance()
        val h = cal.get(Calendar.HOUR_OF_DAY)
        val m = cal.get(Calendar.MINUTE)
        val g = IntArray(GlyphHalClient.GRID_CELLS)
        // Hours on top (rows 1..5), minutes on bottom (rows 7..11)
        stampDigit(g, h / 10, 1, 3, 255)
        stampDigit(g, h % 10, 1, 7, 255)
        stampDigit(g, m / 10, 7, 3, 200)
        stampDigit(g, m % 10, 7, 7, 200)
        // Blinking separator dots at row 6
        val dot = if ((tick / 5) % 2 == 0) 220 else 40
        g[6 * N + 5] = dot
        g[6 * N + 7] = dot
        return g
    }

    fun renderBatteryRing(percent: Int, charging: Boolean, tick: Int): IntArray {
        val g = IntArray(GlyphHalClient.GRID_CELLS)
        val p = percent.coerceIn(0, 100)
        val cx = 6.0
        val cy = 6.0
        val sweepMax = (p / 100.0) * 2.0 * PI
        for (r in 0 until N) {
            for (c in 0 until N) {
                if (!GlyphHalClient.isValidCell(r, c)) continue
                val dist = hypot(c - cx, r - cy)
                if (dist in 4.7..6.4) {
                    // Angle clockwise from 12 o'clock
                    var angle = atan2(c - cx, -(r - cy))
                    if (angle < 0) angle += 2.0 * PI
                    if (angle <= sweepMax) {
                        val pulse = if (charging) {
                            (180 + 75 * sin(tick * 0.35 - angle)).toInt().coerceIn(80, 255)
                        } else 240
                        g[r * N + c] = pulse
                    } else {
                        g[r * N + c] = 22
                    }
                }
            }
        }
        // Center indicator: lightning bolt when charging, or mini digits
        if (charging) {
            val bolt = listOf(
                Pair(3, 7), Pair(4, 6), Pair(5, 5), Pair(6, 5), Pair(6, 6),
                Pair(6, 7), Pair(7, 7), Pair(8, 6), Pair(9, 5)
            )
            val glow = (170 + 85 * sin(tick * 0.45)).toInt().coerceIn(90, 255)
            for ((r, c) in bolt) g[r * N + c] = glow
        } else {
            val tens = (p / 10).coerceAtMost(9)
            val ones = p % 10
            if (p == 100) {
                for (r in 5..7) for (c in 5..7) g[r * N + c] = 255
            } else {
                stampDigit(g, tens, 4, 3, 220)
                stampDigit(g, ones, 4, 7, 220)
            }
        }
        return g
    }

    fun renderDragonRing(tick: Int): IntArray {
        val g = IntArray(GlyphHalClient.GRID_CELLS)
        val cx = 6.0
        val cy = 6.0
        val headAngle = ((tick * 0.28) % (2.0 * PI))
        for (r in 0 until N) {
            for (c in 0 until N) {
                if (!GlyphHalClient.isValidCell(r, c)) continue
                val dist = hypot(c - cx, r - cy)
                if (dist in 4.6..6.4) {
                    var angle = atan2(c - cx, -(r - cy))
                    if (angle < 0) angle += 2.0 * PI
                    var diff = headAngle - angle
                    while (diff < 0) diff += 2.0 * PI
                    while (diff >= 2.0 * PI) diff -= 2.0 * PI
                    val tail = when {
                        diff < 0.6 -> 255
                        diff < 2.2 -> ((1.0 - (diff - 0.6) / 1.6) * 220).toInt()
                        else -> 24
                    }
                    g[r * N + c] = tail.coerceIn(0, 255)
                } else if (dist < 2.1) {
                    // Inner frog heart pulse
                    val p = (90 + 80 * sin(tick * 0.25)).toInt().coerceIn(30, 200)
                    g[r * N + c] = p
                }
            }
        }
        return g
    }

    fun renderRfRadar(tick: Int): IntArray {
        val g = IntArray(GlyphHalClient.GRID_CELLS)
        val cx = 6.0
        val cy = 6.0
        val beam = ((tick * 0.24) % (2.0 * PI))
        for (r in 0 until N) {
            for (c in 0 until N) {
                if (!GlyphHalClient.isValidCell(r, c)) continue
                val dist = hypot(c - cx, r - cy)
                if (dist < 0.8) {
                    g[r * N + c] = 255
                    continue
                }
                var angle = atan2(c - cx, -(r - cy))
                if (angle < 0) angle += 2.0 * PI
                var diff = beam - angle
                while (diff < 0) diff += 2.0 * PI
                val sweep = if (diff < 1.35) ((1.0 - diff / 1.35) * 255).toInt() else 0
                val ring = if (dist in 2.7..3.3 || dist in 5.5..6.3) 38 else 0
                g[r * N + c] = maxOf(sweep, ring).coerceIn(0, 255)
            }
        }
        return g
    }

    fun renderRipple(tick: Int, speed: Double = 0.45): IntArray {
        val g = IntArray(GlyphHalClient.GRID_CELLS)
        val cx = 6.0
        val cy = 6.0
        val radius = (tick * speed) % 8.5
        for (r in 0 until N) {
            for (c in 0 until N) {
                if (!GlyphHalClient.isValidCell(r, c)) continue
                val dist = hypot(c - cx, r - cy)
                val delta = kotlin.math.abs(dist - radius)
                if (delta < 1.4) {
                    g[r * N + c] = ((1.0 - delta / 1.4) * 255).toInt().coerceIn(0, 255)
                }
            }
        }
        return g
    }

    fun renderFrame(
        preset: GlyphPreset,
        tick: Int,
        batteryPercent: Int,
        charging: Boolean,
        customSlots: Array<IntArray>,
        customTimelines: Array<List<IntArray>>? = null,
    ): Pair<IntArray, Int> {
        fun customFrame(slotIndex: Int): IntArray {
            val timeline = customTimelines?.getOrNull(slotIndex)
            if (!timeline.isNullOrEmpty()) {
                val frameIdx = Math.floorMod(tick, timeline.size)
                return timeline[frameIdx]
            }
            return customSlots.getOrElse(slotIndex) { EMPTY }
        }
        return when (preset) {
            GlyphPreset.FROG -> {
                val mod = tick % 34
                val frame = when (mod) {
                    28, 31 -> FROG_HALF_BLINK
                    29, 30 -> FROG_CLOSED
                    else -> FROG_OPEN
                }
                Pair(frame, 0)
            }
            GlyphPreset.DRAGON_RING -> Pair(renderDragonRing(tick), 0)
            GlyphPreset.RF_RADAR -> Pair(renderRfRadar(tick), 0)
            GlyphPreset.SHIELD -> Pair(SHIELD_ART, 0)
            GlyphPreset.DARK_EYE -> {
                val frame = if ((tick / 8) % 2 == 0) DARK_EYE_OPEN else DARK_EYE_SLIT
                val scale = 0.55f + 0.35f * sin(tick * 0.25).toFloat()
                val scaled = IntArray(frame.size) { (frame[it] * scale).toInt().coerceIn(0, 255) }
                Pair(scaled, 0)
            }
            GlyphPreset.TOR_ONION -> Pair(renderRipple(tick, 0.35), 0)
            GlyphPreset.VAULT -> Pair(VAULT_ART, 0)
            GlyphPreset.ALERT -> {
                val on = (tick / 3) % 2 == 0
                Pair(if (on) ALERT_ART else EMPTY, if (on) 255 else 0)
            }
            GlyphPreset.CLOCK -> Pair(renderClockFrame(tick), 0)
            GlyphPreset.BATTERY -> Pair(renderBatteryRing(batteryPercent, charging, tick), 0)
            GlyphPreset.CALL_WAVE -> {
                val wave = renderRipple(tick, 0.55)
                val red = if ((tick / 4) % 2 == 0) 200 else 0
                Pair(wave, red)
            }
            GlyphPreset.TORCH -> Pair(TORCH_FULL, 0)
            GlyphPreset.CUSTOM_1 -> Pair(customFrame(0), 0)
            GlyphPreset.CUSTOM_2 -> Pair(customFrame(1), 0)
            GlyphPreset.CUSTOM_3 -> Pair(customFrame(2), 0)
        }
    }
}
