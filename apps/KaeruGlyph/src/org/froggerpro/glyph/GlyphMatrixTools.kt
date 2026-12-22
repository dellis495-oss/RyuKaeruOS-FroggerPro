/*
 * SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
 * SPDX-License-Identifier: GPL-3.0-only
 * Pure 13x13 Glyph Matrix tools: Studio transforms/stamps/ASCII import-export,
 * scrolling pixel text marquee, countdown/Pomodoro arc renderer, bubble level
 * tilt mapper, visual metronome, HAL self-test patterns, Quiet Hours, and
 * per-app notification cue rules. 100% offline.
 */
package org.froggerpro.glyph

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt

enum class MarqueeSpeed(val label: String, val stepMs: Long) {
    SLOW("Slow", 160L),
    NORMAL("Normal", 100L),
    FAST("Fast", 60L),
}

enum class StudioStamp(val label: String) {
    RING("Ring"),
    CROSSHAIR("Crosshair"),
    HEART("Heart"),
    SKULL("Bug/Skull"),
    ARROW("Arrow"),
    CHECKER("Checker"),
    TEXT_CHAR("Text Char"),
}

enum class HalDiagPattern(val label: String, val subtitle: String, val frameMs: Long) {
    BRIGHTNESS_RAMP("Brightness Ramp", "All 137 LEDs 0→100%→0", 55L),
    ROW_COL_SCAN("Row & Col Scan", "Sweeps rows 0–12 then cols 0–12", 140L),
    SPIRAL_CHASE("Spiral Chase", "Walks all 137 valid LEDs in spiral", 40L),
    SINGLE_LED_PROBE("Single LED Probe", "Light exact physical LED 0..136", 120L),
    RED_LED_PULSE("Red LED Pulse", "Dedicated Red Alert LED 0→255→0", 55L),
}

enum class QuietHoursAction(val id: String, val label: String) {
    MUTE("mute", "Mute Glyph"),
    DIM_15("dim", "Dim to 15%");

    companion object {
        fun fromId(id: String?): QuietHoursAction =
            entries.find { it.id == id } ?: MUTE
    }
}

data class AppCueRule(
    val packageName: String,
    val presetId: String,
    val redAlertFlash: Boolean = false,
)

object GlyphMatrixTools {
    private const val N = GlyphHalClient.GRID_SIZE
    private const val CELLS = GlyphHalClient.GRID_CELLS

    // -------------------------------------------------------------------------
    // Studio Transform Tools (13x13 circular mask is D4-symmetric)
    // -------------------------------------------------------------------------

    fun rotate90Cw(grid: IntArray): IntArray {
        val out = IntArray(CELLS)
        for (r in 0 until N) {
            for (c in 0 until N) {
                val nr = c
                val nc = N - 1 - r
                if (GlyphHalClient.isValidCell(r, c) && GlyphHalClient.isValidCell(nr, nc)) {
                    out[nr * N + nc] = grid.getOrElse(r * N + c) { 0 }.coerceIn(0, 255)
                }
            }
        }
        return out
    }

    fun flipHorizontal(grid: IntArray): IntArray {
        val out = IntArray(CELLS)
        for (r in 0 until N) {
            for (c in 0 until N) {
                val nc = N - 1 - c
                if (GlyphHalClient.isValidCell(r, c) && GlyphHalClient.isValidCell(r, nc)) {
                    out[r * N + nc] = grid.getOrElse(r * N + c) { 0 }.coerceIn(0, 255)
                }
            }
        }
        return out
    }

    fun flipVertical(grid: IntArray): IntArray {
        val out = IntArray(CELLS)
        for (r in 0 until N) {
            val nr = N - 1 - r
            for (c in 0 until N) {
                if (GlyphHalClient.isValidCell(r, c) && GlyphHalClient.isValidCell(nr, c)) {
                    out[nr * N + c] = grid.getOrElse(r * N + c) { 0 }.coerceIn(0, 255)
                }
            }
        }
        return out
    }

    fun overlayGrid(base: IntArray, overlay: IntArray): IntArray {
        val out = IntArray(CELLS)
        for (r in 0 until N) {
            for (c in 0 until N) {
                if (!GlyphHalClient.isValidCell(r, c)) continue
                val idx = r * N + c
                val ov = overlay.getOrElse(idx) { 0 }.coerceIn(0, 255)
                out[idx] = if (ov > 0) ov else base.getOrElse(idx) { 0 }.coerceIn(0, 255)
            }
        }
        return out
    }

    // -------------------------------------------------------------------------
    // Procedural Pattern Stamps
    // -------------------------------------------------------------------------

    private val HEART_ASCII = listOf(
        ".............",
        ".............",
        "...##...##...",
        "..####.####..",
        ".###########.",
        ".###########.",
        "..#########..",
        "...#######...",
        "....#####....",
        ".....###.....",
        "......#......",
        ".............",
        ".............",
    )

    private val SKULL_ASCII = listOf(
        ".............",
        "....#####....",
        "...#######...",
        "..#########..",
        "..##..#..##..",
        "..##..#..##..",
        "..#########..",
        "...###.###...",
        "...#######...",
        "....#.#.#....",
        "....#.#.#....",
        ".............",
        ".............",
    )

    private val ARROW_ASCII = listOf(
        "......#......",
        ".....###.....",
        "....#####....",
        "...#######...",
        "..##.###.##..",
        ".#...###...#.",
        ".....###.....",
        ".....###.....",
        ".....###.....",
        ".....###.....",
        ".....###.....",
        ".............",
        ".............",
    )

    fun renderStamp(stamp: StudioStamp, level: Int = 255, textChar: Char = 'K'): IntArray {
        val lvl = level.coerceIn(1, 255)
        val g = IntArray(CELLS)
        when (stamp) {
            StudioStamp.RING -> {
                for (r in 0 until N) {
                    for (c in 0 until N) {
                        if (!GlyphHalClient.isValidCell(r, c)) continue
                        val d = hypot(c - 6.0, r - 6.0)
                        if (d in 4.6..6.3) g[r * N + c] = lvl
                    }
                }
            }
            StudioStamp.CROSSHAIR -> {
                for (i in 0 until N) {
                    if (GlyphHalClient.isValidCell(6, i)) g[6 * N + i] = lvl
                    if (GlyphHalClient.isValidCell(i, 6)) g[i * N + 6] = lvl
                }
                for (r in 0 until N) {
                    for (c in 0 until N) {
                        if (!GlyphHalClient.isValidCell(r, c)) continue
                        val d = hypot(c - 6.0, r - 6.0)
                        if (d in 2.6..3.4) g[r * N + c] = (lvl * 0.6f).roundToInt().coerceAtLeast(1)
                    }
                }
            }
            StudioStamp.HEART -> scaleAsciiInto(g, HEART_ASCII, lvl)
            StudioStamp.SKULL -> scaleAsciiInto(g, SKULL_ASCII, lvl)
            StudioStamp.ARROW -> scaleAsciiInto(g, ARROW_ASCII, lvl)
            StudioStamp.CHECKER -> {
                for (r in 0 until N) {
                    for (c in 0 until N) {
                        if (GlyphHalClient.isValidCell(r, c) && ((r + c) % 2 == 0)) {
                            g[r * N + c] = lvl
                        }
                    }
                }
            }
            StudioStamp.TEXT_CHAR -> {
                val glyph = glyphForChar(textChar)
                val w = glyph[0].length
                // Render 2x scaled (6x10) centered when it fits cleanly, or 1x centered if wider
                if (w <= 3) {
                    val startR = 1
                    val startC = (N - w * 2) / 2
                    for (dr in 0 until 5) {
                        for (dc in 0 until w) {
                            if (glyph[dr][dc] != '#') continue
                            for (sr in 0..1) {
                                for (sc in 0..1) {
                                    val r = startR + dr * 2 + sr
                                    val c = startC + dc * 2 + sc
                                    if (GlyphHalClient.isValidCell(r, c)) g[r * N + c] = lvl
                                }
                            }
                        }
                    }
                } else {
                    val startR = 4
                    val startC = (N - w) / 2
                    for (dr in 0 until 5) {
                        for (dc in 0 until w) {
                            val r = startR + dr
                            val c = startC + dc
                            if (glyph[dr][dc] == '#' && GlyphHalClient.isValidCell(r, c)) {
                                g[r * N + c] = lvl
                            }
                        }
                    }
                }
            }
        }
        return g
    }

    private fun scaleAsciiInto(dst: IntArray, lines: List<String>, level: Int) {
        val raw = GlyphArtLibrary.fromAscii(lines)
        for (i in 0 until CELLS) {
            if (raw[i] > 0) dst[i] = ((raw[i] / 255f) * level).roundToInt().coerceIn(1, 255)
        }
    }

    // -------------------------------------------------------------------------
    // Offline ASCII Art Copy / Paste Export & Import
    // -------------------------------------------------------------------------

    fun exportFrameAscii(grid: IntArray): String {
        val sb = StringBuilder(N * (N + 1))
        for (r in 0 until N) {
            for (c in 0 until N) {
                if (!GlyphHalClient.isValidCell(r, c)) {
                    sb.append('.')
                } else {
                    val v = grid.getOrElse(r * N + c) { 0 }.coerceIn(0, 255)
                    sb.append(
                        when {
                            v >= 200 -> '#'
                            v >= 110 -> 'o'
                            v >= 35 -> ':'
                            else -> '.'
                        }
                    )
                }
            }
            if (r < N - 1) sb.append('\n')
        }
        return sb.toString()
    }

    fun importFrameAscii(text: String): IntArray {
        val lines = text.lineSequence()
            .map { it.trimEnd() }
            .filter { it.isNotBlank() && !it.startsWith("---") && !it.startsWith("//") && !it.uppercase().startsWith("# KAERU") }
            .toList()
        val g = IntArray(CELLS)
        for (r in 0 until minOf(N, lines.size)) {
            val row = lines[r]
            for (c in 0 until minOf(N, row.length)) {
                if (!GlyphHalClient.isValidCell(r, c)) continue
                g[r * N + c] = when (row[c]) {
                    '#', '@', 'X', 'x', '*' -> 255
                    'o', 'O', '+' -> 150
                    ':', '-', '~' -> 70
                    else -> 0
                }
            }
        }
        return g
    }

    fun exportTimelineAscii(frames: List<IntArray>, fps: Float): String {
        if (frames.isEmpty()) return exportFrameAscii(IntArray(CELLS))
        if (frames.size == 1) return exportFrameAscii(frames[0])
        val sb = StringBuilder()
        sb.append("# KAERU_GLYPH FPS=").append(fps.coerceIn(2f, 12f).roundToInt()).append('\n')
        frames.forEachIndexed { idx, frame ->
            if (idx > 0) sb.append("\n---\n")
            sb.append(exportFrameAscii(frame))
        }
        return sb.toString()
    }

    fun importTimelineAscii(text: String): Pair<List<IntArray>, Float?> {
        var parsedFps: Float? = null
        val cleanedLines = mutableListOf<String>()
        for (rawLine in text.lineSequence()) {
            val trimmed = rawLine.trim()
            if (trimmed.uppercase().startsWith("# KAERU_GLYPH")) {
                val fpsMatch = Regex("FPS\\s*=\\s*(\\d+(?:\\.\\d+)?)", RegexOption.IGNORE_CASE).find(trimmed)
                parsedFps = fpsMatch?.groupValues?.getOrNull(1)?.toFloatOrNull()?.coerceIn(2f, 12f)
            } else {
                cleanedLines.add(rawLine)
            }
        }
        val chunks = cleanedLines.joinToString("\n")
            .split(Regex("(?m)^\\s*---.*$"))
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .take(8)
        val frames = if (chunks.isEmpty()) {
            listOf(IntArray(CELLS))
        } else {
            chunks.map { importFrameAscii(it) }
        }
        return Pair(frames, parsedFps)
    }

    // -------------------------------------------------------------------------
    // Crisp 3x5 / 4x5 Pixel Bitmap Font & Scrolling Text Marquee
    // -------------------------------------------------------------------------

    private val FONT_5H: Map<Char, Array<String>> = mapOf(
        'A' to arrayOf(".#.", "#.#", "###", "#.#", "#.#"),
        'B' to arrayOf("##.", "#.#", "##.", "#.#", "##."),
        'C' to arrayOf(".##", "#..", "#..", "#..", ".##"),
        'D' to arrayOf("##.", "#.#", "#.#", "#.#", "##."),
        'E' to arrayOf("###", "#..", "##.", "#..", "###"),
        'F' to arrayOf("###", "#..", "##.", "#..", "#.."),
        'G' to arrayOf(".##", "#..", "#.#", "#.#", ".##"),
        'H' to arrayOf("#.#", "#.#", "###", "#.#", "#.#"),
        'I' to arrayOf("###", ".#.", ".#.", ".#.", "###"),
        'J' to arrayOf("..#", "..#", "..#", "#.#", ".#."),
        'K' to arrayOf("#.#", "#.#", "##.", "#.#", "#.#"),
        'L' to arrayOf("#..", "#..", "#..", "#..", "###"),
        'M' to arrayOf("#..#", "####", "#..#", "#..#", "#..#"),
        'N' to arrayOf("#..#", "##.#", "#.##", "#..#", "#..#"),
        'O' to arrayOf(".#.", "#.#", "#.#", "#.#", ".#."),
        'P' to arrayOf("##.", "#.#", "##.", "#..", "#.."),
        'Q' to arrayOf(".#.", "#.#", "#.#", "##.", "..#"),
        'R' to arrayOf("##.", "#.#", "##.", "#.#", "#.#"),
        'S' to arrayOf(".##", "#..", ".#.", "..#", "##."),
        'T' to arrayOf("###", ".#.", ".#.", ".#.", ".#."),
        'U' to arrayOf("#.#", "#.#", "#.#", "#.#", "###"),
        'V' to arrayOf("#.#", "#.#", "#.#", ".#.", ".#."),
        'W' to arrayOf("#..#", "#..#", "#..#", "####", "#..#"),
        'X' to arrayOf("#.#", "#.#", ".#.", "#.#", "#.#"),
        'Y' to arrayOf("#.#", "#.#", ".#.", ".#.", ".#."),
        'Z' to arrayOf("###", "..#", ".#.", "#..", "###"),
        '0' to arrayOf("###", "#.#", "#.#", "#.#", "###"),
        '1' to arrayOf(".#.", "##.", ".#.", ".#.", "###"),
        '2' to arrayOf("###", "..#", "###", "#..", "###"),
        '3' to arrayOf("###", "..#", "###", "..#", "###"),
        '4' to arrayOf("#.#", "#.#", "###", "..#", "..#"),
        '5' to arrayOf("###", "#..", "###", "..#", "###"),
        '6' to arrayOf("###", "#..", "###", "#.#", "###"),
        '7' to arrayOf("###", "..#", "..#", ".#.", ".#."),
        '8' to arrayOf("###", "#.#", "###", "#.#", "###"),
        '9' to arrayOf("###", "#.#", "###", "..#", "###"),
        ' ' to arrayOf("..", "..", "..", "..", ".."),
        '!' to arrayOf("#", "#", "#", ".", "#"),
        '?' to arrayOf("##.", "..#", ".#.", "...", ".#."),
        '.' to arrayOf(".", ".", ".", ".", "#"),
        ':' to arrayOf(".", "#", ".", "#", "."),
        '-' to arrayOf("...", "...", "###", "...", "..."),
        '+' to arrayOf("...", ".#.", "###", ".#.", "..."),
        '/' to arrayOf("..#", "..#", ".#.", "#..", "#.."),
        '#' to arrayOf("#.#", "###", "#.#", "###", "#.#"),
        '_' to arrayOf("...", "...", "...", "...", "###"),
        '*' to arrayOf("#.#", ".#.", "###", ".#.", "#.#"),
        '<' to arrayOf("..#", ".#.", "#..", ".#.", "..#"),
        '>' to arrayOf("#..", ".#.", "..#", ".#.", "#.."),
        '@' to arrayOf(".##", "#.#", "#.#", "#..", ".##"),
    )

    private fun glyphForChar(ch: Char): Array<String> =
        FONT_5H[ch.uppercaseChar()] ?: FONT_5H['?']!!

    fun textToBitmapColumns(text: String): List<IntArray> {
        val cleaned = text.trim().ifEmpty { "KAERU" }.uppercase()
        val cols = mutableListOf<IntArray>()
        // Leading blank padding so text scrolls cleanly across the 13-col window
        repeat(6) { cols.add(IntArray(5)) }
        for (ch in cleaned) {
            val glyph = glyphForChar(ch)
            val width = glyph[0].length
            for (c in 0 until width) {
                val col = IntArray(5) { r -> if (glyph[r][c] == '#') 255 else 0 }
                cols.add(col)
            }
            cols.add(IntArray(5)) // 1-pixel kerning gap
        }
        repeat(6) { cols.add(IntArray(5)) }
        return cols
    }

    fun renderMarqueeFrame(text: String, scrollOffset: Int, rowStart: Int = 4): IntArray {
        val cols = textToBitmapColumns(text)
        val g = IntArray(CELLS)
        if (cols.isEmpty()) return g
        val total = cols.size
        for (c in 0 until N) {
            val srcCol = cols[Math.floorMod(scrollOffset + c, total)]
            for (dr in 0 until 5) {
                val r = rowStart + dr
                if (srcCol[dr] > 0 && GlyphHalClient.isValidCell(r, c)) {
                    g[r * N + c] = srcCol[dr]
                }
            }
        }
        return g
    }

    // -------------------------------------------------------------------------
    // Glyph Countdown / Pomodoro Timer Renderer
    // -------------------------------------------------------------------------

    private fun stampDigit3x5(grid: IntArray, digit: Int, startR: Int, startC: Int, level: Int) {
        val glyph = FONT_5H[('0'.code + digit.coerceIn(0, 9)).toChar()] ?: return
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

    fun renderCountdownFrame(
        remainingSec: Int,
        totalSec: Int,
        tick: Int,
        completed: Boolean,
    ): Pair<IntArray, Int> {
        val g = IntArray(CELLS)
        val cx = 6.0
        val cy = 6.0
        if (completed || remainingSec <= 0) {
            val on = (tick / 2) % 2 == 0
            val ringLvl = if (on) 255 else 70
            for (r in 0 until N) {
                for (c in 0 until N) {
                    if (!GlyphHalClient.isValidCell(r, c)) continue
                    val dist = hypot(c - cx, r - cy)
                    if (dist in 4.6..6.4) {
                        g[r * N + c] = ringLvl
                    } else if (dist <= 2.4 && on) {
                        g[r * N + c] = 255
                    }
                }
            }
            return Pair(g, if (on) 255 else 0)
        }

        val safeTotal = totalSec.coerceAtLeast(1)
        val clampedRem = remainingSec.coerceIn(0, safeTotal)
        val fraction = clampedRem.toDouble() / safeTotal.toDouble()
        val sweepMax = fraction * 2.0 * PI

        for (r in 0 until N) {
            for (c in 0 until N) {
                if (!GlyphHalClient.isValidCell(r, c)) continue
                val dist = hypot(c - cx, r - cy)
                if (dist in 4.7..6.4) {
                    var angle = atan2(c - cx, -(r - cy))
                    if (angle < 0) angle += 2.0 * PI
                    g[r * N + c] = if (angle <= sweepMax) 245 else 24
                }
            }
        }

        // Center digits: minutes when >= 60s, seconds when < 60s
        val displayNum = if (clampedRem >= 60) {
            ((clampedRem + 59) / 60).coerceIn(1, 99)
        } else {
            clampedRem.coerceIn(0, 59)
        }
        stampDigit3x5(g, displayNum / 10, 4, 3, 235)
        stampDigit3x5(g, displayNum % 10, 4, 7, 235)

        // Pulsing seconds indicator dot at (2, 6) when < 60s
        if (clampedRem < 60 && (tick / 3) % 2 == 0) {
            g[2 * N + 6] = 255
        }
        val redLed = if (clampedRem <= 5 && (tick / 3) % 2 == 0) 140 else 0
        return Pair(g, redLed)
    }

    // -------------------------------------------------------------------------
    // Bubble Level / Tilt Gauge Renderer
    // -------------------------------------------------------------------------

    fun tiltAngleDegrees(gx: Float, gy: Float, gz: Float): Float {
        val horiz = hypot(gx.toDouble(), gy.toDouble())
        val mag = hypot(horiz, gz.toDouble())
        if (mag < 0.1) return 0f
        return Math.toDegrees(atan2(horiz, abs(gz.toDouble()))).toFloat()
    }

    fun isFlatWithinDegrees(gx: Float, gy: Float, gz: Float, thresholdDeg: Float = 2.0f): Boolean {
        val mag = hypot(hypot(gx.toDouble(), gy.toDouble()), gz.toDouble())
        if (mag < 0.5) return false
        return tiltAngleDegrees(gx, gy, gz) <= thresholdDeg
    }

    /**
     * Maps gravity (gx, gy) in m/s² to floating grid coordinates (row, col) around center (6.0, 6.0).
     * Positive gx (right tilt) moves bubble left (towards high side), matching a physical spirit level.
     */
    fun mapTiltToGrid(gx: Float, gy: Float, maxTiltMs2: Float = 5.0f): Pair<Float, Float> {
        val scale = maxTiltMs2.coerceAtLeast(0.5f)
        val normX = (-gx / scale).coerceIn(-1f, 1f)
        val normY = (gy / scale).coerceIn(-1f, 1f)
        // Clamp vector to circular radius 5.0 around center (6, 6)
        val rMag = hypot(normX.toDouble(), normY.toDouble()).toFloat()
        val factor = if (rMag > 1f) 1f / rMag else 1f
        val col = 6.0f + normX * factor * 4.8f
        val row = 6.0f + normY * factor * 4.8f
        return Pair(row, col)
    }

    fun renderBubbleLevelFrame(gx: Float, gy: Float, gz: Float): Pair<IntArray, Boolean> {
        val g = IntArray(CELLS)
        val flat = isFlatWithinDegrees(gx, gy, gz, 2.0f)
        val (br, bc) = mapTiltToGrid(gx, gy)

        // Subtle outer boundary + center crosshair
        for (r in 0 until N) {
            for (c in 0 until N) {
                if (!GlyphHalClient.isValidCell(r, c)) continue
                val distCenter = hypot(c - 6.0, r - 6.0)
                if (distCenter in 5.4..6.4) {
                    g[r * N + c] = 28
                }
            }
        }
        for (i in 4..8) {
            if (GlyphHalClient.isValidCell(6, i)) g[6 * N + i] = maxOf(g[6 * N + i], 48)
            if (GlyphHalClient.isValidCell(i, 6)) g[i * N + 6] = maxOf(g[i * N + 6], 48)
        }

        if (flat) {
            // Bright center confirmation ring + core when flat within ±2°
            for (r in 0 until N) {
                for (c in 0 until N) {
                    if (!GlyphHalClient.isValidCell(r, c)) continue
                    val d = hypot(c - 6.0, r - 6.0)
                    when {
                        d < 1.15 -> g[r * N + c] = 255
                        d in 1.7..2.7 -> g[r * N + c] = 220
                    }
                }
            }
        } else {
            // Glowing spirit bubble around (br, bc)
            for (r in 0 until N) {
                for (c in 0 until N) {
                    if (!GlyphHalClient.isValidCell(r, c)) continue
                    val d = hypot((c - bc).toDouble(), (r - br).toDouble())
                    if (d < 1.85) {
                        val intensity = ((1.0 - d / 1.85) * 255.0).roundToInt().coerceIn(55, 255)
                        g[r * N + c] = maxOf(g[r * N + c], intensity)
                    }
                }
            }
        }
        return Pair(g, flat)
    }

    // -------------------------------------------------------------------------
    // Visual Metronome / Cadence Pulse Renderer
    // -------------------------------------------------------------------------

    fun renderMetronomeFrame(bpm: Int, elapsedMs: Long): Pair<IntArray, Int> {
        val g = IntArray(CELLS)
        val clampedBpm = bpm.coerceIn(40, 180)
        val periodMs = 60_000.0 / clampedBpm.toDouble()
        val safeElapsed = elapsedMs.coerceAtLeast(0L).toDouble()
        val beatIdx = (safeElapsed / periodMs).toInt()
        val phase = (safeElapsed % periodMs) / periodMs // 0.0 .. <1.0
        val downbeat = beatIdx % 4 == 0

        val waveRadius = phase * 6.5
        val centerFlash = if (phase < 0.22) ((1.0 - phase / 0.22) * 255.0).roundToInt() else 35
        val outerRing = if (downbeat && phase < 0.28) 255 else if (phase < 0.2) 170 else 28

        for (r in 0 until N) {
            for (c in 0 until N) {
                if (!GlyphHalClient.isValidCell(r, c)) continue
                val d = hypot(c - 6.0, r - 6.0)
                var v = 0
                if (d < 1.8) v = maxOf(v, centerFlash)
                val waveDelta = abs(d - waveRadius)
                if (waveDelta < 1.15) {
                    val w = ((1.0 - waveDelta / 1.15) * (1.0 - phase * 0.55) * 240.0).roundToInt()
                    v = maxOf(v, w)
                }
                if (d in 5.2..6.4) {
                    v = maxOf(v, outerRing)
                }
                g[r * N + c] = v.coerceIn(0, 255)
            }
        }
        val redLed = if (downbeat && phase < 0.18) 220 else 0
        return Pair(g, redLed)
    }

    // -------------------------------------------------------------------------
    // HAL Hardware Self-Test Patterns
    // -------------------------------------------------------------------------

    fun renderHalDiagFrame(pattern: HalDiagPattern, tick: Int, probeIndex: Int = 0): Pair<IntArray, Int> {
        val g = IntArray(CELLS)
        return when (pattern) {
            HalDiagPattern.BRIGHTNESS_RAMP -> {
                // Smooth 0 -> 255 -> 0 triangle over 40 ticks
                val mod = Math.floorMod(tick, 40)
                val level = if (mod <= 20) (mod * 255) / 20 else ((40 - mod) * 255) / 20
                for (r in 0 until N) {
                    for (c in 0 until N) {
                        if (GlyphHalClient.isValidCell(r, c)) g[r * N + c] = level
                    }
                }
                Pair(g, 0)
            }
            HalDiagPattern.ROW_COL_SCAN -> {
                val phase = Math.floorMod(tick, N * 2)
                if (phase < N) {
                    for (c in 0 until N) {
                        if (GlyphHalClient.isValidCell(phase, c)) g[phase * N + c] = 255
                    }
                } else {
                    val col = phase - N
                    for (r in 0 until N) {
                        if (GlyphHalClient.isValidCell(r, col)) g[r * N + col] = 255
                    }
                }
                Pair(g, 0)
            }
            HalDiagPattern.SPIRAL_CHASE -> {
                val spiral = GlyphHalClient.SPIRAL_COORDS
                val head = Math.floorMod(tick, spiral.size)
                val tailLen = 10
                for (t in 0 until tailLen) {
                    val idx = Math.floorMod(head - t, spiral.size)
                    val (r, c) = spiral[idx]
                    val lvl = (255 - t * 24).coerceIn(25, 255)
                    g[r * N + c] = maxOf(g[r * N + c], lvl)
                }
                Pair(g, 0)
            }
            HalDiagPattern.SINGLE_LED_PROBE -> {
                Pair(GlyphHalClient.gridForSinglePhysicalLed(probeIndex, 255), 0)
            }
            HalDiagPattern.RED_LED_PULSE -> {
                val mod = Math.floorMod(tick, 32)
                val red = if (mod <= 16) (mod * 255) / 16 else ((32 - mod) * 255) / 16
                // Subtle center indicator showing test is active while Red LED pulses
                val dot = (60 + (red / 2)).coerceIn(40, 200)
                g[6 * N + 6] = dot
                g[5 * N + 6] = dot / 2
                g[7 * N + 6] = dot / 2
                g[6 * N + 5] = dot / 2
                g[6 * N + 7] = dot / 2
                Pair(g, red)
            }
        }
    }

    // -------------------------------------------------------------------------
    // Quiet Hours & Per-App Notification Cue Rules
    // -------------------------------------------------------------------------

    fun isWithinQuietHours(hourOfDay: Int, startHour: Int, endHour: Int): Boolean {
        val h = Math.floorMod(hourOfDay, 24)
        val s = Math.floorMod(startHour, 24)
        val e = Math.floorMod(endHour, 24)
        if (s == e) return false
        return if (s < e) {
            h in s until e
        } else {
            // Wraps across midnight, e.g., 22:00 -> 07:00
            h >= s || h < e
        }
    }

    fun serializeAppRules(rules: List<AppCueRule>): String {
        return rules
            .mapNotNull { r ->
                val pkg = r.packageName.trim().replace("|", "").replace("\n", "")
                val pid = r.presetId.trim().replace("|", "").replace("\n", "")
                if (pkg.isEmpty() || pid.isEmpty()) null
                else "$pkg|$pid|${if (r.redAlertFlash) "1" else "0"}"
            }
            .joinToString("\n")
    }

    fun deserializeAppRules(raw: String?): List<AppCueRule> {
        if (raw.isNullOrBlank()) return emptyList()
        val seen = LinkedHashMap<String, AppCueRule>()
        for (line in raw.lineSequence()) {
            val parts = line.trim().split('|')
            if (parts.size < 2) continue
            val pkg = parts[0].trim()
            val presetId = parts[1].trim()
            val red = parts.getOrNull(2)?.trim() == "1"
            if (pkg.isNotEmpty() && presetId.isNotEmpty()) {
                seen[pkg.lowercase()] = AppCueRule(pkg, presetId, red)
            }
        }
        return seen.values.toList()
    }

    fun findRuleForPackage(rules: List<AppCueRule>, packageName: String): AppCueRule? {
        val target = packageName.trim().lowercase()
        if (target.isEmpty()) return null
        return rules.find { it.packageName.trim().lowercase() == target }
    }
}
