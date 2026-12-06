/*
 * SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
 * SPDX-License-Identifier: GPL-3.0-only
 * Singleton coroutine animation engine driving Nothing Phone (4a) Pro's Glyph Matrix & Red LED.
 */
package org.froggerpro.glyph

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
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

    /** Wakes a static preset loop so it re-renders now (e.g. brightness changed). */
    private val refreshSignal = Channel<Unit>(Channel.CONFLATED)

    /** Call after a setting that changes the rendered frame (brightness, custom slot). */
    fun refresh() {
        refreshSignal.trySend(Unit)
    }

    private val _state = MutableStateFlow(GlyphUiState())
    val state: StateFlow<GlyphUiState> = _state.asStateFlow()

    fun refreshHalStatus(ctx: Context) {
        val appCtx = ctx.applicationContext
        scope.launch {
            val avail = GlyphHalClient.isMatrixAvailable()
            val count = GlyphHalClient.getPixelCount()
            val red = GlyphHalClient.isRedLedSupported()
            val aod = GlyphPrefs.getAlwaysOnPresetId(appCtx)
            _state.update {
                it.copy(
                    halAvailable = avail,
                    pixelCount = count,
                    redLedSupported = red,
                    alwaysOnPresetId = aod,
                )
            }
            if (aod.isNotEmpty() && activeJob == null && GlyphPrefs.isMasterEnabled(appCtx)) {
                val preset = GlyphPreset.entries.find { it.id == aod }
                if (preset != null) startPresetLoopLocked(appCtx, preset, durationMs = 0L)
            }
        }
    }

    fun setFaceDown(ctx: Context, faceDown: Boolean) {
        val appCtx = ctx.applicationContext
        scope.launch {
            if (_state.value.flipFaceDown == faceDown) return@launch
            _state.update { it.copy(flipFaceDown = faceDown) }
            if (faceDown && GlyphPrefs.isMasterEnabled(appCtx) && GlyphPrefs.isFlipToGlyph(appCtx)) {
                playOneShotCueLocked(appCtx, "frog")
            }
        }
    }

    fun setTorch(ctx: Context, on: Boolean) {
        val appCtx = ctx.applicationContext
        _state.update { it.copy(torchOn = on) }
        scope.launch {
            activeJob?.cancel()
            activeJob = null
            if (on) {
                _state.update {
                    it.copy(
                        torchOn = true,
                        activePreset = GlyphPreset.TORCH,
                        liveGrid = GlyphArtLibrary.TORCH_FULL,
                        statusText = "Matrix Torch ON",
                    )
                }
                GlyphHalClient.setAlwaysOn(true)
                GlyphHalClient.sendGridFrame(GlyphArtLibrary.TORCH_FULL, 1.0f)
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
            activeJob?.cancel()
            activeJob = null
            val scale = GlyphPrefs.getBrightness(appCtx)
            _state.update {
                it.copy(
                    liveGrid = copy,
                    torchOn = false,
                    activePreset = null,
                    statusText = "Studio Live Preview",
                )
            }
            GlyphHalClient.sendGridFrame(copy, scale)
        }
    }

    fun toggleAlwaysOn(ctx: Context, preset: GlyphPreset?) {
        val appCtx = ctx.applicationContext
        val id = preset?.id ?: ""
        GlyphPrefs.setAlwaysOnPresetId(appCtx, id)
        scope.launch {
            _state.update { it.copy(alwaysOnPresetId = id) }
            if (preset != null && GlyphPrefs.isMasterEnabled(appCtx)) {
                startPresetLoopLocked(appCtx, preset, durationMs = 0L)
            } else {
                clearAllLocked()
            }
        }
    }

    fun startPresetLoop(ctx: Context, preset: GlyphPreset, durationMs: Long = 0L) {
        val appCtx = ctx.applicationContext
        val safeDuration = durationMs.coerceAtLeast(0L)
        scope.launch {
            startPresetLoopLocked(appCtx, preset, safeDuration)
        }
    }

    private fun startPresetLoopLocked(appCtx: Context, preset: GlyphPreset, durationMs: Long) {
        val safeDuration = durationMs.coerceAtLeast(0L)
        if (!GlyphPrefs.isMasterEnabled(appCtx) && preset != GlyphPreset.TORCH) return
        activeJob?.cancel()
        var customSlots = GlyphPrefs.loadAllCustomSlots(appCtx)
        _state.update {
            it.copy(
                activePreset = preset,
                torchOn = preset == GlyphPreset.TORCH,
                statusText = if (safeDuration > 0L) "Playing: ${preset.title}" else "Active: ${preset.title}",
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
            val staticHold = !preset.animated && safeDuration == 0L
            while (isActive) {
                val now = System.currentTimeMillis()
                // Battery is a sticky-broadcast lookup; poll it every 5 s, not every frame.
                if (now - batteryReadAt >= BATTERY_POLL_MS) {
                    battery = readBattery(appCtx)
                    batteryReadAt = now
                }
                val (battPct, isCharging) = battery
                val (frame, redLed) = GlyphArtLibrary.renderFrame(
                    preset, tick, battPct, isCharging, customSlots
                )
                val brightness = if (preset == GlyphPreset.TORCH) 1.0f else GlyphPrefs.getBrightness(appCtx)
                val changed = lastFrame == null || !frame.contentEquals(lastFrame) ||
                    brightness != lastBrightness || redLed != lastRed
                // Send only what changed; static frames get a slow heartbeat in case the HAL drops them.
                if (changed || now - lastSentAt >= STATIC_HEARTBEAT_MS) {
                    _state.update { it.copy(liveGrid = frame, redLedLevel = redLed) }
                    GlyphHalClient.sendGridFrame(frame, brightness)
                    if (redLed != lastRed) GlyphHalClient.setRedLed(redLed)
                    lastFrame = frame; lastBrightness = brightness; lastRed = redLed; lastSentAt = now
                }
                if (staticHold) {
                    // Sleep until brightness/slot changes (refresh()) or the heartbeat / battery poll is due.
                    val refreshed = withTimeoutOrNull(BATTERY_POLL_MS) { refreshSignal.receive() } != null
                    if (refreshed) customSlots = GlyphPrefs.loadAllCustomSlots(appCtx)
                } else {
                    delay(FRAME_MS)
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
        // Only OS security-posture cues are gated by isSecurityCues(); Flip-to-Glyph/boot ("frog"),
        // notifications, calls, and charging have their own independent toggles.
        val isSecurityCue = c in setOf("ops", "hardened", "dark", "lab", "rf", "tor", "vault", "warn", "burn", "alert")
        if (isSecurityCue && !GlyphPrefs.isSecurityCues(appCtx)) {
            return
        }
        when (c) {
            "frog" -> startPresetLoopLocked(appCtx, GlyphPreset.FROG, 3200L)
            "ops" -> startPresetLoopLocked(appCtx, GlyphPreset.DRAGON_RING, 2600L)
            "hardened" -> startPresetLoopLocked(appCtx, GlyphPreset.SHIELD, 2600L)
            "dark" -> startPresetLoopLocked(appCtx, GlyphPreset.DARK_EYE, 2800L)
            "lab", "rf" -> startPresetLoopLocked(appCtx, GlyphPreset.RF_RADAR, 3000L)
            "tor" -> startPresetLoopLocked(appCtx, GlyphPreset.TOR_ONION, 2800L)
            "vault" -> startPresetLoopLocked(appCtx, GlyphPreset.VAULT, 2400L)
            "warn", "burn", "alert" -> startPresetLoopLocked(appCtx, GlyphPreset.ALERT, 3400L)
            "charge" -> startPresetLoopLocked(appCtx, GlyphPreset.BATTERY, 4000L)
            "notif" -> {
                val id = GlyphPrefs.getNotifPresetId(appCtx)
                val p = GlyphPreset.entries.find { it.id == id } ?: GlyphPreset.FROG
                startPresetLoopLocked(appCtx, p, 2400L)
            }
            "call" -> {
                val id = GlyphPrefs.getCallPresetId(appCtx)
                val p = GlyphPreset.entries.find { it.id == id } ?: GlyphPreset.CALL_WAVE
                // Safety timeout (90 s) in case TelephonyManager IDLE state is missed.
                startPresetLoopLocked(appCtx, p, 90_000L)
            }
            else -> startPresetLoopLocked(appCtx, GlyphPreset.FROG, 2400L)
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
        activeJob?.cancel()
        activeJob = null
        _state.update {
            it.copy(
                liveGrid = GlyphArtLibrary.EMPTY,
                activePreset = null,
                torchOn = false,
                redLedLevel = 0,
                statusText = "Off",
            )
        }
        GlyphHalClient.setAlwaysOn(false)
        GlyphHalClient.clearMatrix()
        GlyphHalClient.setRedLed(0)
    }

    private fun resumeIdleOrClearLocked(ctx: Context) {
        val aod = GlyphPrefs.getAlwaysOnPresetId(ctx)
        val preset = if (aod.isNotEmpty() && GlyphPrefs.isMasterEnabled(ctx)) {
            GlyphPreset.entries.find { it.id == aod }
        } else null
        if (preset != null) {
            startPresetLoopLocked(ctx, preset, 0L)
        } else {
            clearAllLocked()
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
