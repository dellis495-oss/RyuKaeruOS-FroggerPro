// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Live Telemetry & Security HUD renderer for Nothing Phone (4a) Pro's 13x13 circular Glyph Matrix.
// Pure Kotlin so it runs identically in Android and host unit tests.
package org.froggerpro.glyph

import kotlin.math.abs
import kotlin.math.roundToInt

enum class TelemetryPosture(val id: String, val label: String) {
    NORMAL("normal", "Normal"),
    HARDENED("hardened", "Hardened"),
    DARK("dark", "Dark"),
    TOR("tor", "Tor"),
    AIRGAP("airgap", "Airgap"),
    RF("rf", "RF Silent"),
    ;

    companion object {
        fun fromId(raw: String?): TelemetryPosture {
            val clean = raw?.trim()?.lowercase() ?: return NORMAL
            return entries.firstOrNull { it.id == clean } ?: NORMAL
        }
    }
}

data class TelemetryState(
    val posture: TelemetryPosture = TelemetryPosture.NORMAL,
    val micActive: Boolean = false,
    val cameraActive: Boolean = false,
    val sshActive: Boolean = false,
    val usbNcmActive: Boolean = false,
    val idsAlert: Boolean = false,
    val transferProgressPct: Int? = null, // 0..100 (KaeruDrop)
    val sdrSignalPct: Int? = null,        // 0..100 (KaeruSDR)
    val tick: Int = 0,
) {
    fun clamped(): TelemetryState = copy(
        transferProgressPct = transferProgressPct?.coerceIn(0, 100),
        sdrSignalPct = sdrSignalPct?.coerceIn(0, 100),
    )

    fun toJson(): String {
        val c = clamped()
        return buildString {
            append('{')
            append("\"posture\":\"").append(c.posture.id).append("\",")
            append("\"mic\":").append(c.micActive).append(',')
            append("\"camera\":").append(c.cameraActive).append(',')
            append("\"ssh\":").append(c.sshActive).append(',')
            append("\"usb_ncm\":").append(c.usbNcmActive).append(',')
            append("\"ids_alert\":").append(c.idsAlert).append(',')
            append("\"transfer_pct\":").append(c.transferProgressPct ?: "null").append(',')
            append("\"sdr_pct\":").append(c.sdrSignalPct ?: "null")
            append('}')
        }
    }
}

/**
 * Pure 13x13 circular AW20144 HUD composer:
 * - IDS alert overrides the frame with a high-contrast pulsing X + Red Alert LED.
 * - Top rows (1..2) show posture state (Dark/Tor/Hardened/Airgap/RF).
 * - Dedicated perimeter LEDs indicate live Mic, Camera, SSH, and USB-NCM activity.
 * - Row 6 renders a 0..100% progress bar for KaeruDrop transfers.
 * - Row 9 renders a 0..100% signal strength bar for KaeruSDR.
 */
object GlyphTelemetryHud {
    const val GRID_SIZE = PostureTriggers.GRID_SIZE
    const val GRID_CELLS = PostureTriggers.GRID_CELLS

    // Valid circular cells for active hardware/network status indicators.
    val MIC_LED = 4 to 0
    val CAMERA_LED = 4 to 12
    val SSH_LED = 8 to 0
    val USB_NCM_LED = 8 to 12

    fun render(state: TelemetryState): PostureFrame {
        val s = state.clamped()
        if (s.idsAlert) {
            return PostureTriggers.renderIdsAlertFlash(s.tick)
        }

        val g = IntArray(GRID_CELLS)
        val dimCap = if (s.posture == TelemetryPosture.RF || s.posture == TelemetryPosture.AIRGAP) 64 else 255
        fun set(r: Int, c: Int, v: Int) {
            if (PostureTriggers.isValidCell(r, c)) {
                g[r * GRID_SIZE + c] = maxOf(g[r * GRID_SIZE + c], v.coerceIn(0, dimCap))
            }
        }

        // Posture header (top arc rows 1..2)
        when (s.posture) {
            TelemetryPosture.NORMAL -> {
                set(1, 6, 90)
            }
            TelemetryPosture.HARDENED -> {
                for (c in 3..9) set(1, c, 150)
                set(2, 6, 175)
            }
            TelemetryPosture.DARK -> {
                val pulse = if (s.tick % 2 == 0) 140 else 75
                for (c in 4..8) set(1, c, pulse)
                set(2, 5, pulse / 2)
                set(2, 7, pulse / 2)
            }
            TelemetryPosture.TOR -> {
                val pulse = if (s.tick % 2 == 0) 180 else 100
                set(1, 6, pulse)
                for (c in 4..8) set(2, c, pulse - 20)
                set(3, 6, 120)
            }
            TelemetryPosture.AIRGAP, TelemetryPosture.RF -> {
                set(1, 5, 36)
                set(1, 6, 48)
                set(1, 7, 36)
            }
        }

        // Active subsystem indicator LEDs
        if (s.micActive) {
            set(MIC_LED.first, MIC_LED.second, 230)
            set(MIC_LED.first + 1, MIC_LED.second, 130)
        }
        if (s.cameraActive) {
            set(CAMERA_LED.first, CAMERA_LED.second, 230)
            set(CAMERA_LED.first + 1, CAMERA_LED.second, 130)
        }
        if (s.sshActive) {
            set(SSH_LED.first, SSH_LED.second, 210)
            set(SSH_LED.first - 1, SSH_LED.second, 120)
        }
        if (s.usbNcmActive) {
            set(USB_NCM_LED.first, USB_NCM_LED.second, 210)
            set(USB_NCM_LED.first - 1, USB_NCM_LED.second, 120)
        }

        // KaeruDrop transfer progress bar (row 6, cols 1..11 = 11 LEDs)
        s.transferProgressPct?.let { pct ->
            drawBar(g, row = 6, startCol = 1, endCol = 11, pct = pct, activeLevel = 220, trackLevel = 28, dimCap = dimCap)
        }

        // KaeruSDR signal strength bar (row 9, cols 2..10 = 9 LEDs)
        s.sdrSignalPct?.let { pct ->
            drawBar(g, row = 9, startCol = 2, endCol = 10, pct = pct, activeLevel = 200, trackLevel = 24, dimCap = dimCap)
        }

        val redLed = when {
            s.micActive || s.cameraActive -> 90
            else -> 0
        }
        return PostureFrame(g, redLedLevel = redLed)
    }

    private fun drawBar(
        grid: IntArray,
        row: Int,
        startCol: Int,
        endCol: Int,
        pct: Int,
        activeLevel: Int,
        trackLevel: Int,
        dimCap: Int,
    ) {
        val width = (endCol - startCol + 1).coerceAtLeast(1)
        val lit = ((pct.coerceIn(0, 100) / 100f) * width).roundToInt()
        for (i in 0 until width) {
            val c = startCol + i
            if (!PostureTriggers.isValidCell(row, c)) continue
            val level = if (i < lit) {
                if (i == lit - 1 && pct > 0) maxOf(activeLevel, 240) else activeLevel
            } else {
                trackLevel
            }
            val capped = level.coerceIn(0, dimCap)
            if (capped > grid[row * GRID_SIZE + c]) {
                grid[row * GRID_SIZE + c] = capped
            }
        }
    }

    /** Count lit pixels on a bar row (used by HUD summaries and tests). */
    fun litCountOnRow(frame: PostureFrame, row: Int, threshold: Int = 100): Int {
        if (row !in 0 until GRID_SIZE) return 0
        var n = 0
        for (c in 0 until GRID_SIZE) {
            if (frame.grid[row * GRID_SIZE + c] >= threshold) n++
        }
        return n
    }

    /** Normalize an SDR dBFS power value (default -95..-15 dBFS) to 0..100%. */
    fun normalizeSdrDb(powerDb: Float, floorDb: Float = -95f, ceilDb: Float = -15f): Int {
        val span = (ceilDb - floorDb).takeIf { abs(it) > 1e-3f } ?: 80f
        return (((powerDb - floorDb) / span) * 100f).roundToInt().coerceIn(0, 100)
    }
}
