/*
 * SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
 * SPDX-License-Identifier: GPL-3.0-only
 * Singleton coroutine animation engine driving Nothing Phone (4a) Pro's Glyph Matrix & Red LED.
 * Supports multi-frame Studio custom slots, Quiet Hours, per-app notification cues,
 * offline utility modes (Countdown, Marquee, Bubble Level, Metronome), and HAL self-tests.
 */
package org.froggerpro.glyph

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.BatteryManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.Executors

enum class LiveUtilityMode {
    NONE,
    COUNTDOWN,
    MARQUEE,
    BUBBLE_LEVEL,
    METRONOME,
    HAL_DIAG,
}

data class GlyphUiState(
    val liveGrid: IntArray = GlyphArtLibrary.EMPTY,
    val activePreset: GlyphPreset? = null,
    val alwaysOnPresetId: String = "",
    val torchOn: Boolean = false,
    val redLedLevel: Int = 0,
    val flipFaceDown: Boolean = false,
    val halAvailable: Boolean = false,
    val redLedSupported: Boolean = false,
    val pixelCount: Int = GlyphHalClient.PHYSICAL_LEDS,
    val statusText: String = "Idle",
    val utilityMode: LiveUtilityMode = LiveUtilityMode.NONE,
    val countdownRemainingSec: Int = 0,
    val countdownTotalSec: Int = 0,
    val countdownRunning: Boolean = false,
    val countdownCompleted: Boolean = false,
    val levelFlat: Boolean = false,
    val levelAngleDeg: Float = 0f,
    val activeDiagPattern: HalDiagPattern? = null,
    val halLastWriteMs: Double = 0.0,
    val halAvgWriteMs: Double = 0.0,
    val halTotalWrites: Long = 0L,
    val quietHoursActive: Boolean = false,
)

object GlyphEngine {
    // Single-threaded dispatcher serializes all activeJob state transitions and HAL calls in FIFO order.
    private val glyphDispatcher = Executors.newSingleThreadExecutor { r ->
        Thread(r, "KaeruGlyphEngine").apply { isDaemon = true }
    }.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + glyphDispatcher)
    private var activeJob: Job? = null

    private const val FRAME_MS = 90L
    private const val BATTERY_POLL_MS = 5_000L
    private const val STATIC_HEARTBEAT_MS = 30_000L

    /** Wakes a static preset loop so it re-renders now (e.g. brightness or custom slot changed). */
    private val refreshSignal = Channel<Unit>(Channel.CONFLATED)

    // Utility runtime state
    @Volatile private var currentMetronomeBpm: Int = 120
    @Volatile private var currentDiagProbeIndex: Int = 0
    @Volatile private var countdownPaused: Boolean = false
    private var countdownRemainingInternal: Int = 0
    private var countdownTotalInternal: Int = 0

    // Bubble level sensor management (always unregistered when leaving level mode)
    private var levelSensorManager: SensorManager? = null
    private var levelSensorListener: SensorEventListener? = null
    private var lastLevelSentNs: Long = 0L

    /** Call after a setting that changes the rendered frame (brightness, custom slot, quiet hours). */
    fun refresh() {
        refreshSignal.trySend(Unit)
    }

    private val _state = MutableStateFlow(GlyphUiState())
    val state: StateFlow<GlyphUiState> = _state.asStateFlow()

    private fun isQuietMuted(appCtx: Context): Boolean =
        GlyphPrefs.isQuietHoursNow(appCtx) && GlyphPrefs.getQuietAction(appCtx) == QuietHoursAction.MUTE

    private fun effectiveBrightness(appCtx: Context, isTorch: Boolean = false): Float {
        if (isTorch) return 1.0f
        val base = GlyphPrefs.getBrightness(appCtx)
        return if (GlyphPrefs.isQuietHoursNow(appCtx) && GlyphPrefs.getQuietAction(appCtx) == QuietHoursAction.DIM_15) {
            minOf(base, 0.15f)
        } else {
            base
        }
    }

    private fun sendFrameAndSyncStats(grid: IntArray, brightnessScale: Float) {
        GlyphHalClient.sendGridFrame(grid, brightnessScale)
        val stats = GlyphHalClient.getTimingStats()
        _state.update {
            it.copy(
                halLastWriteMs = stats.lastWriteMs,
                halAvgWriteMs = stats.avgWriteMs,
                halTotalWrites = stats.totalWrites,
            )
        }
    }

    private fun stopLevelSensorLocked() {
        val sm = levelSensorManager
        val listener = levelSensorListener
        if (sm != null && listener != null) {
            runCatching { sm.unregisterListener(listener) }
        }
        levelSensorManager = null
        levelSensorListener = null
    }

    fun resetHalTimingStats() {
        scope.launch {
            GlyphHalClient.resetTimingStats()
            _state.update {
                it.copy(halLastWriteMs = 0.0, halAvgWriteMs = 0.0, halTotalWrites = 0L)
            }
        }
    }

    fun refreshHalStatus(ctx: Context) {
        val appCtx = ctx.applicationContext
        scope.launch {
            val avail = GlyphHalClient.isMatrixAvailable()
            val count = GlyphHalClient.getPixelCount()
            val red = GlyphHalClient.isRedLedSupported()
            val aod = GlyphPrefs.getAlwaysOnPresetId(appCtx)
            val stats = GlyphHalClient.getTimingStats()
            val quietNow = GlyphPrefs.isQuietHoursNow(appCtx)
            _state.update {
                it.copy(
                    halAvailable = avail,
                    pixelCount = count,
                    redLedSupported = red,
                    alwaysOnPresetId = aod,
                    halLastWriteMs = stats.lastWriteMs,
                    halAvgWriteMs = stats.avgWriteMs,
                    halTotalWrites = stats.totalWrites,
                    quietHoursActive = quietNow,
                )
            }
            if (aod.isNotEmpty() && activeJob == null && levelSensorListener == null && GlyphPrefs.isMasterEnabled(appCtx)) {
                val preset = GlyphPreset.entries.find { it.id == aod }
                if (preset != null && !isQuietMuted(appCtx)) {
                    startPresetLoopLocked(appCtx, preset, durationMs = 0L, honorQuietMute = true)
                }
            }
        }
    }

    fun setFaceDown(ctx: Context, faceDown: Boolean) {
        val appCtx = ctx.applicationContext
        scope.launch {
            if (_state.value.flipFaceDown == faceDown) return@launch
            _state.update { it.copy(flipFaceDown = faceDown) }
            if (faceDown && GlyphPrefs.isMasterEnabled(appCtx) && GlyphPrefs.isFlipToGlyph(appCtx)) {
                if (isQuietMuted(appCtx)) {
                    _state.update { it.copy(quietHoursActive = true, statusText = "Quiet Hours (Muted)") }
                    return@launch
                }
                val flipId = GlyphPrefs.getFlipPresetId(appCtx)
                val preset = GlyphPreset.entries.find { it.id == flipId } ?: GlyphPreset.FROG
                startPresetLoopLocked(appCtx, preset, durationMs = 3200L, honorQuietMute = true)
            }
        }
    }

    fun setTorch(ctx: Context, on: Boolean) {
        val appCtx = ctx.applicationContext
        _state.update { it.copy(torchOn = on) }
        scope.launch {
            stopLevelSensorLocked()
            activeJob?.cancel()
            activeJob = null
            if (on) {
                _state.update {
                    it.copy(
                        torchOn = true,
                        activePreset = GlyphPreset.TORCH,
                        utilityMode = LiveUtilityMode.NONE,
                        activeDiagPattern = null,
                        countdownRunning = false,
                        liveGrid = GlyphArtLibrary.TORCH_FULL,
                        statusText = "Matrix Torch ON",
                    )
                }
                GlyphHalClient.setAlwaysOn(true)
                sendFrameAndSyncStats(GlyphArtLibrary.TORCH_FULL, 1.0f)
            } else {
                _state.update { it.copy(torchOn = false) }
                resumeIdleOrClearLocked(appCtx)
            }
        }
    }

    fun setManualRedLed(level: Int) {
        val clamped = level.coerceIn(0, 255)
        scope.launch {
            _state.update { it.copy(redLedLevel = clamped) }
            GlyphHalClient.setRedLed(clamped)
        }
    }

    fun sendLiveStudioFrame(ctx: Context, grid: IntArray) {
        val appCtx = ctx.applicationContext
        val copy = grid.copyOf()
        scope.launch {
            stopLevelSensorLocked()
            activeJob?.cancel()
            activeJob = null
            val scale = effectiveBrightness(appCtx, isTorch = false)
            _state.update {
                it.copy(
                    liveGrid = copy,
                    torchOn = false,
                    activePreset = null,
                    utilityMode = LiveUtilityMode.NONE,
                    activeDiagPattern = null,
                    countdownRunning = false,
                    statusText = "Studio Live Preview",
                    quietHoursActive = GlyphPrefs.isQuietHoursNow(appCtx),
                )
            }
            sendFrameAndSyncStats(copy, scale)
        }
    }

    fun toggleAlwaysOn(ctx: Context, preset: GlyphPreset?) {
        val appCtx = ctx.applicationContext
        val id = preset?.id ?: ""
        GlyphPrefs.setAlwaysOnPresetId(appCtx, id)
        scope.launch {
            _state.update { it.copy(alwaysOnPresetId = id) }
            if (preset != null && GlyphPrefs.isMasterEnabled(appCtx)) {
                startPresetLoopLocked(appCtx, preset, durationMs = 0L, honorQuietMute = false)
            } else {
                clearAllLocked()
            }
        }
    }

    fun startPresetLoop(ctx: Context, preset: GlyphPreset, durationMs: Long = 0L) {
        val appCtx = ctx.applicationContext
        val safeDuration = durationMs.coerceAtLeast(0L)
        scope.launch {
            startPresetLoopLocked(appCtx, preset, safeDuration, honorQuietMute = false)
        }
    }

    private fun startPresetLoopLocked(
        appCtx: Context,
        preset: GlyphPreset,
        durationMs: Long,
        honorQuietMute: Boolean = false,
        overrideRedPulse: Boolean = false,
        customStatus: String? = null,
    ) {
        val safeDuration = durationMs.coerceAtLeast(0L)
        if (!GlyphPrefs.isMasterEnabled(appCtx) && preset != GlyphPreset.TORCH) return
        val quietNow = GlyphPrefs.isQuietHoursNow(appCtx)
        if (honorQuietMute && quietNow && GlyphPrefs.getQuietAction(appCtx) == QuietHoursAction.MUTE) {
            _state.update { it.copy(quietHoursActive = true, statusText = "Quiet Hours (Muted)") }
            return
        }
        stopLevelSensorLocked()
        activeJob?.cancel()
        var studioSlots = GlyphPrefs.loadAllStudioSlots(appCtx)
        var customCovers = Array(3) { s -> studioSlots[s].frames.firstOrNull() ?: GlyphArtLibrary.EMPTY }
        var customTimelines = Array(3) { s -> studioSlots[s].frames }
        val customIdx = preset.customSlotIndex

        _state.update {
            it.copy(
                activePreset = preset,
                torchOn = preset == GlyphPreset.TORCH,
                utilityMode = LiveUtilityMode.NONE,
                activeDiagPattern = null,
                countdownRunning = false,
                quietHoursActive = quietNow,
                statusText = customStatus ?: if (safeDuration > 0L) "Playing: ${preset.title}" else "Active: ${preset.title}",
            )
        }
        activeJob = scope.launch {
            GlyphHalClient.setAlwaysOn(safeDuration == 0L)
            val startTime = System.currentTimeMillis()
            var tick = 0
            var battery = readBattery(appCtx)
            var batteryReadAt = System.currentTimeMillis()
            var lastFrame: IntArray? = null
            var lastBrightness = -1f
            var lastRed = -1
            var lastSentAt = 0L

            while (isActive) {
                if (refreshSignal.tryReceive().isSuccess) {
                    studioSlots = GlyphPrefs.loadAllStudioSlots(appCtx)
                    customCovers = Array(3) { s -> studioSlots[s].frames.firstOrNull() ?: GlyphArtLibrary.EMPTY }
                    customTimelines = Array(3) { s -> studioSlots[s].frames }
                }

                val now = System.currentTimeMillis()
                val currentlyQuiet = GlyphPrefs.isQuietHoursNow(appCtx)
                if (currentlyQuiet != _state.value.quietHoursActive) {
                    _state.update { it.copy(quietHoursActive = currentlyQuiet) }
                }
                if (honorQuietMute && currentlyQuiet && GlyphPrefs.getQuietAction(appCtx) == QuietHoursAction.MUTE) {
                    clearAllLocked()
                    return@launch
                }

                // Battery is a sticky-broadcast lookup; poll it every 5 s, not every frame.
                if (now - batteryReadAt >= BATTERY_POLL_MS) {
                    battery = readBattery(appCtx)
                    batteryReadAt = now
                }
                val (battPct, isCharging) = battery
                val (frame, baseRedLed) = GlyphArtLibrary.renderFrame(
                    preset = preset,
                    tick = tick,
                    batteryPercent = battPct,
                    charging = isCharging,
                    customSlots = customCovers,
                    customTimelines = customTimelines,
                )
                val redLed = if (overrideRedPulse) {
                    if ((tick / 3) % 2 == 0) 255 else 0
                } else {
                    baseRedLed
                }
                val brightness = effectiveBrightness(appCtx, isTorch = preset == GlyphPreset.TORCH)
                val changed = lastFrame == null || !frame.contentEquals(lastFrame) ||
                    brightness != lastBrightness || redLed != lastRed
                // Send only what changed; static frames get a slow heartbeat in case the HAL drops them.
                if (changed || now - lastSentAt >= STATIC_HEARTBEAT_MS) {
                    _state.update { it.copy(liveGrid = frame, redLedLevel = redLed) }
                    sendFrameAndSyncStats(frame, brightness)
                    if (redLed != lastRed) GlyphHalClient.setRedLed(redLed)
                    lastFrame = frame; lastBrightness = brightness; lastRed = redLed; lastSentAt = now
                }

                val animatedNow = if (customIdx != null) {
                    studioSlots[customIdx].frames.size > 1
                } else {
                    preset.animated
                }
                val staticHold = !animatedNow && !overrideRedPulse && safeDuration == 0L
                if (staticHold) {
                    // Sleep until brightness/slot changes (refresh()) or the heartbeat / battery poll is due.
                    val refreshed = withTimeoutOrNull(BATTERY_POLL_MS) { refreshSignal.receive() } != null
                    if (refreshed) {
                        studioSlots = GlyphPrefs.loadAllStudioSlots(appCtx)
                        customCovers = Array(3) { s -> studioSlots[s].frames.firstOrNull() ?: GlyphArtLibrary.EMPTY }
                        customTimelines = Array(3) { s -> studioSlots[s].frames }
                    }
                } else {
                    val stepDelay = if (customIdx != null && studioSlots[customIdx].frames.size > 1) {
                        (1000f / studioSlots[customIdx].fps.coerceIn(2f, 12f)).toLong().coerceAtLeast(60L)
                    } else {
                        FRAME_MS
                    }
                    delay(stepDelay)
                }
                tick++
                if (safeDuration > 0L && System.currentTimeMillis() - startTime >= safeDuration) {
                    break
                }
            }
            if (isActive && safeDuration > 0L) {
                resumeIdleOrClearLocked(appCtx)
            }
        }
    }

    fun playNotificationForPackage(ctx: Context, packageName: String) {
        val appCtx = ctx.applicationContext
        scope.launch {
            if (!GlyphPrefs.isMasterEnabled(appCtx)) return@launch
            if (isQuietMuted(appCtx)) {
                _state.update { it.copy(quietHoursActive = true, statusText = "Quiet Hours (Muted)") }
                return@launch
            }
            val rules = GlyphPrefs.getAppCueRules(appCtx)
            val rule = GlyphMatrixTools.findRuleForPackage(rules, packageName)
            if (rule != null) {
                val preset = GlyphPreset.entries.find { it.id == rule.presetId } ?: GlyphPreset.FROG
                startPresetLoopLocked(
                    appCtx = appCtx,
                    preset = preset,
                    durationMs = 2600L,
                    honorQuietMute = true,
                    overrideRedPulse = rule.redAlertFlash,
                    customStatus = "App Cue: ${preset.title}",
                )
            } else {
                playOneShotCueLocked(appCtx, "notif")
            }
        }
    }

    fun playAppCueRulePreview(ctx: Context, rule: AppCueRule) {
        val appCtx = ctx.applicationContext
        scope.launch {
            val preset = GlyphPreset.entries.find { it.id == rule.presetId } ?: GlyphPreset.FROG
            startPresetLoopLocked(
                appCtx = appCtx,
                preset = preset,
                durationMs = 2400L,
                honorQuietMute = false,
                overrideRedPulse = rule.redAlertFlash,
                customStatus = "Preview: ${rule.packageName}",
            )
        }
    }

    fun playOneShotCue(ctx: Context, cue: String) {
        val appCtx = ctx.applicationContext
        scope.launch {
            playOneShotCueLocked(appCtx, cue)
        }
    }

    private fun playOneShotCueLocked(appCtx: Context, cue: String) {
        val c = cue.lowercase()
        if (c == "clear" || c == "off") {
            clearAllLocked()
            return
        }
        if (!GlyphPrefs.isMasterEnabled(appCtx)) return
        if (isQuietMuted(appCtx)) {
            _state.update { it.copy(quietHoursActive = true, statusText = "Quiet Hours (Muted)") }
            return
        }
        // Only OS security-posture cues are gated by isSecurityCues(); Flip-to-Glyph/boot ("frog"),
        // notifications, calls, charging, and covert duress have their own handling.
        val isSecurityCue = c in setOf(
            "ops", "hardened", "dark", "lab", "rf", "tor", "vault", "warn", "burn", "alert",
            "evil_twin", "ble_tracker", "rf_anomaly", "killswitch_trip",
        )
        if (isSecurityCue && !GlyphPrefs.isSecurityCues(appCtx)) {
            return
        }
        when (c) {
            "frog" -> startPresetLoopLocked(appCtx, GlyphPreset.FROG, 3200L, honorQuietMute = true)
            "ops" -> startPresetLoopLocked(appCtx, GlyphPreset.DRAGON_RING, 2600L, honorQuietMute = true)
            "hardened" -> startPresetLoopLocked(appCtx, GlyphPreset.SHIELD, 2600L, honorQuietMute = true)
            "dark" -> startPresetLoopLocked(appCtx, GlyphPreset.DARK_EYE, 2800L, honorQuietMute = true)
            "lab", "rf" -> startPresetLoopLocked(appCtx, GlyphPreset.RF_RADAR, 3000L, honorQuietMute = true)
            "tor" -> startPresetLoopLocked(appCtx, GlyphPreset.TOR_ONION, 2800L, honorQuietMute = true)
            "vault" -> startPresetLoopLocked(appCtx, GlyphPreset.VAULT, 2400L, honorQuietMute = true)
            "warn", "burn", "alert" -> startPresetLoopLocked(appCtx, GlyphPreset.ALERT, 3400L, honorQuietMute = true)
            "evil_twin" -> triggerTacticalAlertLocked(appCtx, TacticalAlert.EVIL_TWIN, 3600L)
            "ble_tracker" -> triggerTacticalAlertLocked(appCtx, TacticalAlert.BLE_TRACKER, 4000L)
            "rf_anomaly" -> triggerTacticalAlertLocked(appCtx, TacticalAlert.RF_ANOMALY, 3200L)
            "duress_covert" -> triggerTacticalAlertLocked(appCtx, TacticalAlert.DURESS_COVERT, 4800L)
            "killswitch_trip" -> triggerTacticalAlertLocked(appCtx, TacticalAlert.KILLSWITCH_TRIP, 4000L)
            "charge" -> startPresetLoopLocked(appCtx, GlyphPreset.BATTERY, 4000L, honorQuietMute = true)
            "notif" -> {
                val id = GlyphPrefs.getNotifPresetId(appCtx)
                val p = GlyphPreset.entries.find { it.id == id } ?: GlyphPreset.FROG
                startPresetLoopLocked(appCtx, p, 2400L, honorQuietMute = true)
            }
            "call" -> {
                val id = GlyphPrefs.getCallPresetId(appCtx)
                val p = GlyphPreset.entries.find { it.id == id } ?: GlyphPreset.CALL_WAVE
                // Safety timeout (90 s) in case TelephonyManager IDLE state is missed.
                startPresetLoopLocked(appCtx, p, 90_000L, honorQuietMute = true)
            }
            else -> startPresetLoopLocked(appCtx, GlyphPreset.FROG, 2400L, honorQuietMute = true)
        }
    }

    // -------------------------------------------------------------------------
    // Offline Utility Matrix Modes
    // -------------------------------------------------------------------------

    fun startCountdown(ctx: Context, totalSeconds: Int) {
        val appCtx = ctx.applicationContext
        val safeTotal = totalSeconds.coerceIn(5, 99 * 60)
        scope.launch {
            stopLevelSensorLocked()
            activeJob?.cancel()
            countdownTotalInternal = safeTotal
            countdownRemainingInternal = safeTotal
            countdownPaused = false
            launchCountdownLoopLocked(appCtx)
        }
    }

    fun pauseResumeCountdown(ctx: Context) {
        val appCtx = ctx.applicationContext
        scope.launch {
            if (_state.value.utilityMode != LiveUtilityMode.COUNTDOWN) return@launch
            if (_state.value.countdownCompleted) {
                countdownRemainingInternal = countdownTotalInternal.coerceAtLeast(60)
                countdownPaused = false
                activeJob?.cancel()
                launchCountdownLoopLocked(appCtx)
                return@launch
            }
            countdownPaused = !countdownPaused
            _state.update {
                it.copy(
                    countdownRunning = !countdownPaused,
                    statusText = if (countdownPaused) "Timer Paused" else "Timer Running",
                )
            }
        }
    }

    fun resetCountdown(ctx: Context) {
        val appCtx = ctx.applicationContext
        scope.launch {
            countdownPaused = false
            countdownRemainingInternal = 0
            countdownTotalInternal = 0
            _state.update {
                it.copy(
                    countdownRemainingSec = 0,
                    countdownTotalSec = 0,
                    countdownRunning = false,
                    countdownCompleted = false,
                )
            }
            resumeIdleOrClearLocked(appCtx)
        }
    }

    private fun launchCountdownLoopLocked(appCtx: Context) {
        _state.update {
            it.copy(
                activePreset = null,
                torchOn = false,
                utilityMode = LiveUtilityMode.COUNTDOWN,
                activeDiagPattern = null,
                countdownTotalSec = countdownTotalInternal,
                countdownRemainingSec = countdownRemainingInternal,
                countdownRunning = !countdownPaused,
                countdownCompleted = false,
                statusText = "Timer Running",
            )
        }
        activeJob = scope.launch {
            GlyphHalClient.setAlwaysOn(true)
            var tick = 0
            var lastTickAt = System.currentTimeMillis()
            var lastRed = -1
            var completedTicks = 0
            while (isActive) {
                val now = System.currentTimeMillis()
                if (!countdownPaused && countdownRemainingInternal > 0 && now - lastTickAt >= 1000L) {
                    val elapsedSec = ((now - lastTickAt) / 1000L).toInt().coerceAtLeast(1)
                    countdownRemainingInternal = (countdownRemainingInternal - elapsedSec).coerceAtLeast(0)
                    lastTickAt = now
                } else if (countdownPaused) {
                    lastTickAt = now
                }
                val done = countdownRemainingInternal <= 0
                val (frame, redLed) = GlyphMatrixTools.renderCountdownFrame(
                    remainingSec = countdownRemainingInternal,
                    totalSec = countdownTotalInternal,
                    tick = tick,
                    completed = done,
                )
                val scale = effectiveBrightness(appCtx)
                _state.update {
                    it.copy(
                        liveGrid = frame,
                        redLedLevel = redLed,
                        countdownRemainingSec = countdownRemainingInternal,
                        countdownTotalSec = countdownTotalInternal,
                        countdownRunning = !countdownPaused && !done,
                        countdownCompleted = done,
                        statusText = when {
                            done -> "Timer Complete!"
                            countdownPaused -> "Timer Paused"
                            else -> "Timer ${countdownRemainingInternal / 60}m ${countdownRemainingInternal % 60}s"
                        },
                    )
                }
                sendFrameAndSyncStats(frame, scale)
                if (redLed != lastRed) {
                    GlyphHalClient.setRedLed(redLed)
                    lastRed = redLed
                }
                if (done) {
                    completedTicks++
                    if (completedTicks > 30) { // ~6 seconds completion pulse
                        GlyphHalClient.setRedLed(0)
                        _state.update { it.copy(redLedLevel = 0, countdownRunning = false) }
                        break
                    }
                }
                tick++
                delay(200L)
            }
        }
    }

    fun startMarquee(ctx: Context, text: String, speed: MarqueeSpeed) {
        val appCtx = ctx.applicationContext
        val cleaned = text.trim().ifEmpty { "KAERU" }.take(32)
        GlyphPrefs.setMarqueeText(appCtx, cleaned)
        GlyphPrefs.setMarqueeSpeed(appCtx, speed)
        scope.launch {
            stopLevelSensorLocked()
            activeJob?.cancel()
            _state.update {
                it.copy(
                    activePreset = null,
                    torchOn = false,
                    utilityMode = LiveUtilityMode.MARQUEE,
                    activeDiagPattern = null,
                    countdownRunning = false,
                    redLedLevel = 0,
                    statusText = "Marquee: $cleaned",
                )
            }
            activeJob = scope.launch {
                GlyphHalClient.setAlwaysOn(true)
                GlyphHalClient.setRedLed(0)
                var offset = 0
                while (isActive) {
                    val frame = GlyphMatrixTools.renderMarqueeFrame(cleaned, offset)
                    val scale = effectiveBrightness(appCtx)
                    _state.update { it.copy(liveGrid = frame) }
                    sendFrameAndSyncStats(frame, scale)
                    offset++
                    delay(speed.stepMs)
                }
            }
        }
    }

    fun startBubbleLevel(ctx: Context) {
        val appCtx = ctx.applicationContext
        scope.launch {
            stopLevelSensorLocked()
            activeJob?.cancel()
            activeJob = null
            val sm = appCtx.getSystemService(SensorManager::class.java)
            val sensor = sm?.getDefaultSensor(Sensor.TYPE_GRAVITY)
                ?: sm?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            if (sm == null || sensor == null) {
                _state.update { it.copy(statusText = "No gravity/accel sensor") }
                return@launch
            }
            GlyphHalClient.setAlwaysOn(true)
            GlyphHalClient.setRedLed(0)
            _state.update {
                it.copy(
                    activePreset = null,
                    torchOn = false,
                    utilityMode = LiveUtilityMode.BUBBLE_LEVEL,
                    activeDiagPattern = null,
                    countdownRunning = false,
                    redLedLevel = 0,
                    statusText = "Bubble Level Active",
                )
            }
            val listener = object : SensorEventListener {
                override fun onSensorChanged(event: SensorEvent) {
                    val nowNs = System.nanoTime()
                    if (nowNs - lastLevelSentNs < 50_000_000L) return // ~20 FPS
                    lastLevelSentNs = nowNs
                    val gx = event.values[0]
                    val gy = event.values[1]
                    val gz = event.values[2]
                    val angle = GlyphMatrixTools.tiltAngleDegrees(gx, gy, gz)
                    val (frame, flat) = GlyphMatrixTools.renderBubbleLevelFrame(gx, gy, gz)
                    scope.launch {
                        if (_state.value.utilityMode != LiveUtilityMode.BUBBLE_LEVEL) return@launch
                        val scale = effectiveBrightness(appCtx)
                        _state.update {
                            it.copy(
                                liveGrid = frame,
                                levelFlat = flat,
                                levelAngleDeg = angle,
                                statusText = if (flat) "Bubble Level · FLAT" else "Bubble Level · ${"%.1f".format(angle)}°",
                            )
                        }
                        sendFrameAndSyncStats(frame, scale)
                    }
                }

                override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
            }
            levelSensorManager = sm
            levelSensorListener = listener
            lastLevelSentNs = 0L
            sm.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
        }
    }

    fun stopBubbleLevelIfActive(ctx: Context) {
        val appCtx = ctx.applicationContext
        scope.launch {
            if (_state.value.utilityMode == LiveUtilityMode.BUBBLE_LEVEL) {
                stopLevelSensorLocked()
                resumeIdleOrClearLocked(appCtx)
            }
        }
    }

    fun startMetronome(ctx: Context, bpm: Int) {
        val appCtx = ctx.applicationContext
        val clamped = bpm.coerceIn(40, 180)
        currentMetronomeBpm = clamped
        GlyphPrefs.setMetronomeBpm(appCtx, clamped)
        scope.launch {
            stopLevelSensorLocked()
            activeJob?.cancel()
            _state.update {
                it.copy(
                    activePreset = null,
                    torchOn = false,
                    utilityMode = LiveUtilityMode.METRONOME,
                    activeDiagPattern = null,
                    countdownRunning = false,
                    statusText = "Metronome · $clamped BPM",
                )
            }
            activeJob = scope.launch {
                GlyphHalClient.setAlwaysOn(true)
                val startNs = System.nanoTime()
                var lastRed = -1
                while (isActive) {
                    val bpmNow = currentMetronomeBpm
                    val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
                    val (frame, redLed) = GlyphMatrixTools.renderMetronomeFrame(bpmNow, elapsedMs)
                    val scale = effectiveBrightness(appCtx)
                    _state.update {
                        it.copy(
                            liveGrid = frame,
                            redLedLevel = redLed,
                            statusText = "Metronome · $bpmNow BPM",
                        )
                    }
                    sendFrameAndSyncStats(frame, scale)
                    if (redLed != lastRed) {
                        GlyphHalClient.setRedLed(redLed)
                        lastRed = redLed
                    }
                    delay(35L)
                }
            }
        }
    }

    fun updateMetronomeBpm(bpm: Int) {
        currentMetronomeBpm = bpm.coerceIn(40, 180)
    }

    // -------------------------------------------------------------------------
    // HAL Hardware Self-Test Suite
    // -------------------------------------------------------------------------

    fun startHalDiag(ctx: Context, pattern: HalDiagPattern, probeIndex: Int = 0) {
        val appCtx = ctx.applicationContext
        currentDiagProbeIndex = probeIndex.coerceIn(0, GlyphHalClient.PHYSICAL_LEDS - 1)
        scope.launch {
            stopLevelSensorLocked()
            activeJob?.cancel()
            _state.update {
                it.copy(
                    activePreset = null,
                    torchOn = false,
                    utilityMode = LiveUtilityMode.HAL_DIAG,
                    activeDiagPattern = pattern,
                    countdownRunning = false,
                    statusText = "HAL Test: ${pattern.label}",
                )
            }
            activeJob = scope.launch {
                GlyphHalClient.setAlwaysOn(true)
                var tick = 0
                var lastRed = -1
                var lastProbe = -1
                while (isActive) {
                    val probeNow = currentDiagProbeIndex
                    val (frame, redLed) = GlyphMatrixTools.renderHalDiagFrame(pattern, tick, probeNow)
                    val needSend = pattern != HalDiagPattern.SINGLE_LED_PROBE || probeNow != lastProbe || tick == 0
                    if (needSend) {
                        _state.update { it.copy(liveGrid = frame, redLedLevel = redLed) }
                        sendFrameAndSyncStats(frame, 1.0f)
                        if (redLed != lastRed) {
                            GlyphHalClient.setRedLed(redLed)
                            lastRed = redLed
                        }
                        lastProbe = probeNow
                    }
                    tick++
                    delay(pattern.frameMs)
                }
            }
        }
    }

    fun updateHalDiagProbe(ctx: Context, probeIndex: Int) {
        val clamped = probeIndex.coerceIn(0, GlyphHalClient.PHYSICAL_LEDS - 1)
        currentDiagProbeIndex = clamped
        if (_state.value.activeDiagPattern != HalDiagPattern.SINGLE_LED_PROBE) {
            startHalDiag(ctx, HalDiagPattern.SINGLE_LED_PROBE, clamped)
        }
    }

    fun stopCallRing(ctx: Context) {
        val appCtx = ctx.applicationContext
        scope.launch {
            if (_state.value.activePreset?.id == GlyphPrefs.getCallPresetId(appCtx)
                || _state.value.activePreset == GlyphPreset.CALL_WAVE
            ) {
                resumeIdleOrClearLocked(appCtx)
            }
        }
    }

    fun clearAll(ctx: Context) {
        scope.launch {
            clearAllLocked()
        }
    }

    private fun clearAllLocked() {
        stopLevelSensorLocked()
        activeJob?.cancel()
        activeJob = null
        _state.update {
            it.copy(
                liveGrid = GlyphArtLibrary.EMPTY,
                activePreset = null,
                torchOn = false,
                redLedLevel = 0,
                utilityMode = LiveUtilityMode.NONE,
                activeDiagPattern = null,
                countdownRunning = false,
                countdownCompleted = false,
                levelFlat = false,
                statusText = "Off",
            )
        }
        GlyphHalClient.setAlwaysOn(false)
        GlyphHalClient.clearMatrix()
        GlyphHalClient.setRedLed(0)
    }

    private fun resumeIdleOrClearLocked(ctx: Context) {
        val aod = GlyphPrefs.getAlwaysOnPresetId(ctx)
        val preset = if (aod.isNotEmpty() && GlyphPrefs.isMasterEnabled(ctx) && !isQuietMuted(ctx)) {
            GlyphPreset.entries.find { it.id == aod }
        } else null
        if (preset != null) {
            startPresetLoopLocked(ctx, preset, 0L, honorQuietMute = true)
        } else {
            clearAllLocked()
        }
    }

    /** Preview a hardware posture/signal trigger frame on the AW20144 matrix & optional Red LED. */
    fun previewPostureTrigger(ctx: Context, signal: PostureSignal, tick: Int = 0, vuLevel: Float = 0.72f) {
        val appCtx = ctx.applicationContext
        scope.launch {
            stopLevelSensorLocked()
            activeJob?.cancel()
            activeJob = null
            val frame = PostureTriggers.render(signal, tick = tick, vuLevel = vuLevel)
            val scale = effectiveBrightness(appCtx)
            _state.update {
                it.copy(
                    liveGrid = frame.grid,
                    redLedLevel = frame.redLedLevel,
                    utilityMode = LiveUtilityMode.NONE,
                    statusText = "Posture: ${signal.label}",
                )
            }
            sendFrameAndSyncStats(frame.grid, scale)
            GlyphHalClient.setRedLed(frame.redLedLevel)
        }
    }

    /** Preview a single frame of a [TacticalAlert] pattern (covert duress keeps status discreet & zero Red LED). */
    fun previewTacticalAlert(ctx: Context, alert: TacticalAlert, tick: Int = 0) {
        val appCtx = ctx.applicationContext
        scope.launch {
            stopLevelSensorLocked()
            activeJob?.cancel()
            activeJob = null
            val frame = GlyphTelemetryHud.renderTacticalAlert(alert, tick = tick)
            val scale = if (alert.covert) 1.0f else effectiveBrightness(appCtx)
            _state.update {
                it.copy(
                    liveGrid = frame.grid,
                    redLedLevel = frame.redLedLevel,
                    utilityMode = LiveUtilityMode.NONE,
                    statusText = if (alert.covert) "HUD: Normal" else "Alert: ${alert.label}",
                )
            }
            sendFrameAndSyncStats(frame.grid, scale)
            GlyphHalClient.setRedLed(frame.redLedLevel)
        }
    }

    /** Animate a [TacticalAlert] pattern at its defined cadence for [durationMs] ms. */
    fun triggerTacticalAlert(ctx: Context, alert: TacticalAlert, durationMs: Long = 3200L) {
        val appCtx = ctx.applicationContext
        scope.launch {
            triggerTacticalAlertLocked(appCtx, alert, durationMs)
        }
    }

    private fun triggerTacticalAlertLocked(appCtx: Context, alert: TacticalAlert, durationMs: Long) {
        if (!alert.isActive) {
            clearAllLocked()
            return
        }
        stopLevelSensorLocked()
        activeJob?.cancel()
        val safeDuration = durationMs.coerceAtLeast(alert.cadenceMs)
        _state.update {
            it.copy(
                activePreset = null,
                torchOn = false,
                utilityMode = LiveUtilityMode.NONE,
                activeDiagPattern = null,
                countdownRunning = false,
                statusText = if (alert.covert) "HUD: Normal" else "Alert: ${alert.label}",
            )
        }
        activeJob = scope.launch {
            GlyphHalClient.setAlwaysOn(false)
            val startMs = System.currentTimeMillis()
            var tick = 0
            var lastRed = -1
            while (isActive) {
                val frame = GlyphTelemetryHud.renderTacticalAlert(alert, tick)
                val scale = if (alert.covert) 1.0f else effectiveBrightness(appCtx)
                _state.update { it.copy(liveGrid = frame.grid, redLedLevel = frame.redLedLevel) }
                sendFrameAndSyncStats(frame.grid, scale)
                if (frame.redLedLevel != lastRed) {
                    GlyphHalClient.setRedLed(frame.redLedLevel)
                    lastRed = frame.redLedLevel
                }
                tick++
                if (System.currentTimeMillis() - startMs >= safeDuration) break
                delay(alert.cadenceMs.coerceAtLeast(80L))
            }
            if (isActive) {
                resumeIdleOrClearLocked(appCtx)
            }
        }
    }

    /** Render a live telemetry/security HUD frame (posture, active sensors, drop/SDR bars, IDS & tactical alerts). */
    fun updateTelemetry(ctx: Context, telemetry: TelemetryState, respectPrefs: Boolean = true) {
        val appCtx = ctx.applicationContext
        scope.launch {
            val isDuress = telemetry.tacticalAlert == TacticalAlert.DURESS_COVERT
            val isCritical = isDuress || telemetry.tacticalAlert == TacticalAlert.KILLSWITCH_TRIP || telemetry.idsAlert
            if (respectPrefs && !GlyphPrefs.isMasterEnabled(appCtx)) return@launch
            if (respectPrefs && !isDuress && !GlyphPrefs.isSecurityCues(appCtx)) return@launch
            if (respectPrefs && !isCritical && isQuietMuted(appCtx)) {
                _state.update { it.copy(quietHoursActive = true, statusText = "Quiet Hours (Muted)") }
                return@launch
            }
            stopLevelSensorLocked()
            activeJob?.cancel()
            activeJob = null
            val frame = GlyphTelemetryHud.render(telemetry)
            val scale = if (isDuress) 1.0f else effectiveBrightness(appCtx)
            val status = when {
                isDuress -> "HUD: Normal"
                telemetry.tacticalAlert.isActive -> "HUD: ${telemetry.tacticalAlert.label.uppercase()}"
                telemetry.idsAlert -> "HUD: IDS ALERT"
                else -> "HUD: ${telemetry.posture.label}"
            }
            _state.update {
                it.copy(
                    liveGrid = frame.grid,
                    redLedLevel = frame.redLedLevel,
                    utilityMode = LiveUtilityMode.NONE,
                    statusText = status,
                )
            }
            sendFrameAndSyncStats(frame.grid, scale)
            GlyphHalClient.setRedLed(frame.redLedLevel)
        }
    }

    private fun readBattery(ctx: Context): Pair<Int, Boolean> {
        val intent = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, 50) ?: 50
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val pct = if (scale > 0) (level * 100) / scale else 50
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        return Pair(pct, charging)
    }
}
