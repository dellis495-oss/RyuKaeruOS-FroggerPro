/*
 * SPDX-License-Identifier: GPL-3.0-only
 * Singleton coroutine animation engine driving Nothing Phone (4a) Pro's Glyph Matrix & Red LED.
 */
package org.froggerpro.glyph

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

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
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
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
        scope.launch {
            val avail = GlyphHalClient.isMatrixAvailable()
            val count = GlyphHalClient.getPixelCount()
            val red = GlyphHalClient.isRedLedSupported()
            val aod = GlyphPrefs.getAlwaysOnPresetId(ctx)
            _state.value = _state.value.copy(
                halAvailable = avail,
                pixelCount = count,
                redLedSupported = red,
                alwaysOnPresetId = aod,
            )
            if (aod.isNotEmpty() && activeJob == null && GlyphPrefs.isMasterEnabled(ctx)) {
                val preset = GlyphPreset.entries.find { it.id == aod }
                if (preset != null) startPresetLoop(ctx, preset, durationMs = 0L)
            }
        }
    }

    fun setFaceDown(ctx: Context, faceDown: Boolean) {
        if (_state.value.flipFaceDown == faceDown) return
        _state.value = _state.value.copy(flipFaceDown = faceDown)
        if (faceDown && GlyphPrefs.isMasterEnabled(ctx) && GlyphPrefs.isFlipToGlyph(ctx)) {
            playOneShotCue(ctx, "frog")
        }
    }

    fun setTorch(ctx: Context, on: Boolean) {
        activeJob?.cancel()
        activeJob = null
        if (on) {
            _state.value = _state.value.copy(
                torchOn = true,
                activePreset = GlyphPreset.TORCH,
                liveGrid = GlyphArtLibrary.TORCH_FULL,
                statusText = "Matrix Torch ON",
            )
            scope.launch {
                GlyphHalClient.setAlwaysOn(true)
                GlyphHalClient.sendGridFrame(GlyphArtLibrary.TORCH_FULL, 1.0f)
            }
        } else {
            _state.value = _state.value.copy(torchOn = false)
            resumeIdleOrClear(ctx)
        }
    }

    fun setManualRedLed(level: Int) {
        val clamped = level.coerceIn(0, 255)
        _state.value = _state.value.copy(redLedLevel = clamped)
        scope.launch {
            GlyphHalClient.setRedLed(clamped)
        }
    }

    fun sendLiveStudioFrame(ctx: Context, grid: IntArray) {
        activeJob?.cancel()
        activeJob = null
        val scale = GlyphPrefs.getBrightness(ctx)
        val copy = grid.copyOf()
        _state.value = _state.value.copy(
            liveGrid = copy,
            torchOn = false,
            activePreset = null,
            statusText = "Studio Live Preview",
        )
        scope.launch {
            GlyphHalClient.sendGridFrame(copy, scale)
        }
    }

    fun toggleAlwaysOn(ctx: Context, preset: GlyphPreset?) {
        val id = preset?.id ?: ""
        GlyphPrefs.setAlwaysOnPresetId(ctx, id)
        _state.value = _state.value.copy(alwaysOnPresetId = id)
        if (preset != null && GlyphPrefs.isMasterEnabled(ctx)) {
            startPresetLoop(ctx, preset, durationMs = 0L)
        } else {
            clearAll(ctx)
        }
    }

    fun startPresetLoop(ctx: Context, preset: GlyphPreset, durationMs: Long = 0L) {
        if (!GlyphPrefs.isMasterEnabled(ctx) && preset != GlyphPreset.TORCH) return
        activeJob?.cancel()
        val appCtx = ctx.applicationContext
        val customSlots = GlyphPrefs.loadAllCustomSlots(appCtx)
        _state.value = _state.value.copy(
            activePreset = preset,
            torchOn = preset == GlyphPreset.TORCH,
            statusText = if (durationMs > 0) "Playing: ${preset.title}" else "Active: ${preset.title}",
        )
        activeJob = scope.launch {
            GlyphHalClient.setAlwaysOn(durationMs == 0L)
            val startTime = System.currentTimeMillis()
            var tick = 0
            var battery = readBattery(appCtx)
            var batteryReadAt = System.currentTimeMillis()
            var lastFrame: IntArray? = null
            var lastBrightness = -1f
            var lastRed = -1
            var lastSentAt = 0L
            val staticHold = !preset.animated && durationMs == 0L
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
                    _state.value = _state.value.copy(liveGrid = frame, redLedLevel = redLed)
                    GlyphHalClient.sendGridFrame(frame, brightness)
                    if (redLed != lastRed) GlyphHalClient.setRedLed(redLed)
                    lastFrame = frame; lastBrightness = brightness; lastRed = redLed; lastSentAt = now
                }
                if (staticHold) {
                    // Sleep until brightness changes (refresh()) or the heartbeat / battery poll is due.
                    withTimeoutOrNull(BATTERY_POLL_MS) { refreshSignal.receive() }
                } else {
                    delay(FRAME_MS)
                }
                tick++
                if (durationMs > 0L && System.currentTimeMillis() - startTime >= durationMs) {
                    break
                }
            }
            if (durationMs > 0L) {
                resumeIdleOrClear(appCtx)
            }
        }
    }

    fun playOneShotCue(ctx: Context, cue: String) {
        val appCtx = ctx.applicationContext
        if (cue == "clear" || cue == "off") {
            clearAll(appCtx)
            return
        }
        if (!GlyphPrefs.isMasterEnabled(appCtx)) return
        if (cue != "notif" && cue != "call" && cue != "charge" && !GlyphPrefs.isSecurityCues(appCtx)) {
            return
        }
        when (cue.lowercase()) {
            "frog" -> startPresetLoop(appCtx, GlyphPreset.FROG, 3200L)
            "ops" -> startPresetLoop(appCtx, GlyphPreset.DRAGON_RING, 2600L)
            "hardened" -> startPresetLoop(appCtx, GlyphPreset.SHIELD, 2600L)
            "dark" -> startPresetLoop(appCtx, GlyphPreset.DARK_EYE, 2800L)
            "lab", "rf" -> startPresetLoop(appCtx, GlyphPreset.RF_RADAR, 3000L)
            "tor" -> startPresetLoop(appCtx, GlyphPreset.TOR_ONION, 2800L)
            "vault" -> startPresetLoop(appCtx, GlyphPreset.VAULT, 2400L)
            "warn", "burn", "alert" -> startPresetLoop(appCtx, GlyphPreset.ALERT, 3400L)
            "charge" -> startPresetLoop(appCtx, GlyphPreset.BATTERY, 4000L)
            "notif" -> {
                val id = GlyphPrefs.getNotifPresetId(appCtx)
                val p = GlyphPreset.entries.find { it.id == id } ?: GlyphPreset.FROG
                startPresetLoop(appCtx, p, 2400L)
            }
            "call" -> {
                val id = GlyphPrefs.getCallPresetId(appCtx)
                val p = GlyphPreset.entries.find { it.id == id } ?: GlyphPreset.CALL_WAVE
                startPresetLoop(appCtx, p, 0L)
            }
            else -> startPresetLoop(appCtx, GlyphPreset.FROG, 2400L)
        }
    }

    fun stopCallRing(ctx: Context) {
        if (_state.value.activePreset?.id == GlyphPrefs.getCallPresetId(ctx)
            || _state.value.activePreset == GlyphPreset.CALL_WAVE) {
            resumeIdleOrClear(ctx)
        }
    }

    fun clearAll(ctx: Context) {
        activeJob?.cancel()
        activeJob = null
        _state.value = _state.value.copy(
            liveGrid = GlyphArtLibrary.EMPTY,
            activePreset = null,
            torchOn = false,
            redLedLevel = 0,
            statusText = "Off",
        )
        scope.launch {
            GlyphHalClient.setAlwaysOn(false)
            GlyphHalClient.clearMatrix()
            GlyphHalClient.setRedLed(0)
        }
    }

    private fun resumeIdleOrClear(ctx: Context) {
        val aod = GlyphPrefs.getAlwaysOnPresetId(ctx)
        val preset = if (aod.isNotEmpty() && GlyphPrefs.isMasterEnabled(ctx)) {
            GlyphPreset.entries.find { it.id == aod }
        } else null
        if (preset != null) {
            startPresetLoop(ctx, preset, 0L)
        } else {
            clearAll(ctx)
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
