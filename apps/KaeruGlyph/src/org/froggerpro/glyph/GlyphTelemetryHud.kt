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

/**
 * Distinct tactical alert states for Nothing Phone (4a) Pro's 13x13 AW20144 Glyph Matrix.
 * Priorities determine preemption order; [DURESS_COVERT] is strictly low-key (zero Red LED,
 * ultra-dim bottom indicator) so an observer is not tipped off.
 */
enum class TacticalAlert(
    val id: String,
    val label: String,
    val priority: Int,
    val covert: Boolean,
    val cadenceMs: Long,
    val usesRedLed: Boolean,
    val description: String,
) {
    NONE("none", "None", 0, false, 0L, false, "No active tactical alert"),
    RF_ANOMALY(
        "rf_anomaly",
        "RF Anomaly",
        10,
        false,
        240L,
        true,
        "RF burst / power-spike anomaly: pulsing diamond spike + brief red pulse",
    ),
    BLE_TRACKER(
        "ble_tracker",
        "BLE Tracker",
        20,
        false,
        400L,
        true,
        "Persistent BLE tracker: dual orbiting beacon sweep + red pulse",
    ),
    EVIL_TWIN(
        "evil_twin",
        "Evil Twin",
        30,
        false,
        160L,
        true,
        "Evil Twin AP / security downgrade: split mirrored chevron strobe + high red LED",
    ),
    KILLSWITCH_TRIP(
        "killswitch_trip",
        "Killswitch",
        40,
        false,
        120L,
        true,
        "Network killswitch tripped: locked outer perimeter + crossbar strobe + max red LED",
    ),
    DURESS_COVERT(
        "duress_covert",
        "Duress",
        50,
        true,
        1600L,
        false,
        "Covert duress cue: ultra-dim bottom-rim breath (<= 28 brightness, zero red LED)",
    ),
    ;

    val isActive: Boolean get() = this != NONE

    companion object {
        val ALERT_STATES: List<TacticalAlert> = entries.filter { it != NONE }

        fun fromId(raw: String?): TacticalAlert {
            val clean = raw?.trim()?.lowercase()?.replace('-', '_') ?: return NONE
            return entries.firstOrNull { it.id == clean } ?: NONE
        }

        fun highestPriority(alerts: Collection<TacticalAlert>): TacticalAlert =
            alerts.maxByOrNull { it.priority } ?: NONE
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
    val tacticalAlert: TacticalAlert = TacticalAlert.NONE,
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
            append("\"tactical_alert\":\"").append(c.tacticalAlert.id).append("\",")
            append("\"transfer_pct\":").append(c.transferProgressPct ?: "null").append(',')
            append("\"sdr_pct\":").append(c.sdrSignalPct ?: "null")
            append('}')
        }
    }
}

/**
 * Pure 13x13 circular AW20144 HUD composer:
 * - DURESS_COVERT overrides everything with an ultra-dim discreet bottom pixel (zero Red LED).
 * - Tactical alerts & IDS alerts override standard HUD telemetry by priority.
 * - Top rows (1..2) show posture state (Dark/Tor/Hardened/Airgap/RF).
 * - Dedicated perimeter LEDs indicate live Mic, Camera, SSH, and USB-NCM activity.
 * - Row 6 renders a 0..100% progress bar for KaeruDrop transfers.
 * - Row 9 renders a 0..100% signal strength bar for KaeruSDR.
 */
object GlyphTelemetryHud {
    const val GRID_SIZE = PostureTriggers.GRID_SIZE
    const val GRID_CELLS = PostureTriggers.GRID_CELLS
    const val COVERT_MAX_BRIGHTNESS = 28

    // Valid circular cells for active hardware/network status indicators.
    val MIC_LED = 4 to 0
    val CAMERA_LED = 4 to 12
    val SSH_LED = 8 to 0
    val USB_NCM_LED = 8 to 12

    private const val IDS_ALERT_PRIORITY = 35

    fun render(state: TelemetryState): PostureFrame {
        val s = state.clamped()
        if (s.tacticalAlert == TacticalAlert.DURESS_COVERT) {
            return renderTacticalAlert(TacticalAlert.DURESS_COVERT, s.tick)
        }
        if (s.tacticalAlert.isActive && (!s.idsAlert || s.tacticalAlert.priority >= IDS_ALERT_PRIORITY)) {
            return renderTacticalAlert(s.tacticalAlert, s.tick)
        }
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

    /** Render one frame of a distinct [TacticalAlert] pattern respecting the 137-LED circular mask. */
    fun renderTacticalAlert(alert: TacticalAlert, tick: Int): PostureFrame {
        val g = IntArray(GRID_CELLS)
        fun set(r: Int, c: Int, v: Int) {
            if (PostureTriggers.isValidCell(r, c)) {
                g[r * GRID_SIZE + c] = maxOf(g[r * GRID_SIZE + c], v.coerceIn(0, 255))
            }
        }
        val t = if (tick < 0) -tick else tick

        return when (alert) {
            TacticalAlert.NONE -> PostureFrame(g, redLedLevel = 0)

            // Split mirrored twin chevrons alternating left/right with center divider strobe
            TacticalAlert.EVIL_TWIN -> {
                val even = (t % 2) == 0
                val leftLvl = if (even) 255 else 75
                val rightLvl = if (even) 75 else 255
                val leftPts = listOf(3 to 4, 4 to 3, 5 to 2, 6 to 2, 7 to 2, 8 to 3, 9 to 4, 6 to 4)
                val rightPts = listOf(3 to 8, 4 to 9, 5 to 10, 6 to 10, 7 to 10, 8 to 9, 9 to 8, 6 to 8)
                for ((r, c) in leftPts) set(r, c, leftLvl)
                for ((r, c) in rightPts) set(r, c, rightLvl)
                if (!even) {
                    for (r in 2..10) set(r, 6, 180)
                }
                PostureFrame(g, redLedLevel = if (even) 220 else 80)
            }

            // Two opposing tracking beacons stepping around an orbital ring
            TacticalAlert.BLE_TRACKER -> {
                val orbit = listOf(
                    2 to 6, 3 to 9, 6 to 10, 9 to 9, 10 to 6, 9 to 3, 6 to 2, 3 to 3,
                )
                val idxA = t % orbit.size
                val idxB = (idxA + orbit.size / 2) % orbit.size
                val tailA = (idxA + orbit.size - 1) % orbit.size
                val tailB = (idxB + orbit.size - 1) % orbit.size
                set(orbit[idxA].first, orbit[idxA].second, 245)
                set(orbit[idxB].first, orbit[idxB].second, 245)
                set(orbit[tailA].first, orbit[tailA].second, 110)
                set(orbit[tailB].first, orbit[tailB].second, 110)
                // Crosshair center dot indicating active lock
                set(6, 6, if (t % 2 == 0) 130 else 65)
                PostureFrame(g, redLedLevel = if (t % 2 == 0) 160 else 20)
            }

            // RF burst/power-spike: expanding diamond + vertical peak spike column
            TacticalAlert.RF_ANOMALY -> {
                val peak = (t % 2) == 0
                val radius = if (peak) 4 else 2
                for (r in 0 until GRID_SIZE) {
                    for (c in 0 until GRID_SIZE) {
                        val manhattan = abs(r - 6) + abs(c - 6)
                        if (manhattan == radius) set(r, c, if (peak) 235 else 150)
                    }
                }
                // Vertical spike bar on column 6
                val spikeSpan = if (peak) 1..11 else 4..8
                for (r in spikeSpan) set(r, 6, if (peak) 255 else 185)
                PostureFrame(g, redLedLevel = if (peak) 90 else 0)
            }

            // Covert duress: strictly ultra-dim bottom-rim breath (<= 28), zero Red LED
            TacticalAlert.DURESS_COVERT -> {
                val phase = t % 4
                val level = when (phase) {
                    0 -> 12
                    1 -> 24
                    2 -> 18
                    else -> 8
                }.coerceAtMost(COVERT_MAX_BRIGHTNESS)
                set(12, 6, level)
                if (phase == 1) {
                    set(12, 5, 8)
                    set(12, 7, 8)
                }
                PostureFrame(g, redLedLevel = 0)
            }

            // Killswitch tripped: solid outer ring + horizontal lockout bar + center lock square
            TacticalAlert.KILLSWITCH_TRIP -> {
                val even = (t % 2) == 0
                val ringLvl = if (even) 255 else 140
                for (r in 0 until GRID_SIZE) {
                    for (c in 0 until GRID_SIZE) {
                        if (!PostureTriggers.isValidCell(r, c)) continue
                        val d = kotlin.math.hypot((c - 6).toDouble(), (r - 6).toDouble())
                        if (d >= 5.1) set(r, c, ringLvl)
                    }
                }
                // Horizontal lockout bar across row 6
                for (c in 1..11) set(6, c, if (even) 255 else 120)
                // Center solid lock square
                for (r in 5..7) for (c in 5..7) set(r, c, if (even) 220 else 255)
                PostureFrame(g, redLedLevel = if (even) 255 else 180)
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
