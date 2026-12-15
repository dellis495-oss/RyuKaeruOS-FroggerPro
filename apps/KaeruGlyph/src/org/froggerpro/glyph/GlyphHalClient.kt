/*
 * SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
 * SPDX-License-Identifier: GPL-3.0-only
 * Direct Binder HAL client for Nothing Phone (4a) Pro's 13x13 circular Glyph Matrix
 * (vendor.nukisystems.nanoglyph.IMatrixLeds/default, 137 physical LEDs)
 * and dedicated Red Alert LED (vendor.nukisystems.nanoglyph.IRedLed/default).
 */
package org.froggerpro.glyph

import android.os.IBinder
import android.os.Parcel
import android.util.Log

data class HalTimingStats(
    val lastWriteMs: Double = 0.0,
    val avgWriteMs: Double = 0.0,
    val totalWrites: Long = 0L,
    val failedWrites: Long = 0L,
)

object GlyphHalClient {
    private const val TAG = "KaeruGlyphHAL"

    private const val MATRIX_SVC = "vendor.nukisystems.nanoglyph.IMatrixLeds/default"
    private const val MATRIX_DESC = "vendor.nukisystems.nanoglyph.IMatrixLeds"
    private const val RED_SVC = "vendor.nukisystems.nanoglyph.IRedLed/default"
    private const val RED_DESC = "vendor.nukisystems.nanoglyph.IRedLed"

    // Exact AIDL transaction codes verified from vendor.nukisystems.nanoglyph-V1-ndk
    private const val TX_MATRIX_IS_AVAILABLE = 1
    private const val TX_MATRIX_GET_PIXEL_COUNT = 3
    private const val TX_MATRIX_START_STREAM = 5
    private const val TX_MATRIX_STOP_STREAM = 6
    private const val TX_MATRIX_SET_SOLID_BRIGHTNESS = 8
    private const val TX_MATRIX_SET_FRAME = 10
    private const val TX_MATRIX_SET_ALWAYS_ON = 12

    private const val TX_RED_IS_SUPPORTED = 1
    private const val TX_RED_SET_BRIGHTNESS = 2
    private const val TX_RED_GET_BRIGHTNESS = 3

    const val GRID_SIZE = 13
    const val GRID_CELLS = GRID_SIZE * GRID_SIZE // 169
    const val PHYSICAL_LEDS = 137

    // Nothing Phone (4a) Pro circular 13x13 trim mask (sum = 137 LEDs)
    val ROW_TRIMS = intArrayOf(4, 2, 1, 1, 0, 0, 0, 0, 0, 1, 1, 2, 4)

    /** Ordered (row, col) coordinates for physical LED indices 0..136, matching gridToPhysical(). */
    val PHYSICAL_COORDS: List<Pair<Int, Int>> = buildList(PHYSICAL_LEDS) {
        for (r in 0 until GRID_SIZE) {
            val trim = ROW_TRIMS[r]
            for (c in trim until (GRID_SIZE - trim)) {
                add(r to c)
            }
        }
    }

    /** Clockwise outer-to-center spiral walk covering all 137 valid physical LEDs exactly once. */
    val SPIRAL_COORDS: List<Pair<Int, Int>> = buildList(PHYSICAL_LEDS) {
        var top = 0
        var bottom = GRID_SIZE - 1
        var left = 0
        var right = GRID_SIZE - 1
        while (top <= bottom && left <= right) {
            for (c in left..right) {
                if (isValidCell(top, c)) add(top to c)
            }
            top++
            for (r in top..bottom) {
                if (isValidCell(r, right)) add(r to right)
            }
            right--
            if (top <= bottom) {
                for (c in right downTo left) {
                    if (isValidCell(bottom, c)) add(bottom to c)
                }
                bottom--
            }
            if (left <= right) {
                for (r in bottom downTo top) {
                    if (isValidCell(r, left)) add(r to left)
                }
                left++
            }
        }
    }

    private val lock = Any()
    @Volatile private var cachedMatrixBinder: IBinder? = null
    @Volatile private var cachedRedBinder: IBinder? = null
    @Volatile private var cachedPixelCount: Int = PHYSICAL_LEDS

    private var lastWriteMs: Double = 0.0
    private var totalWriteMs: Double = 0.0
    private var totalWrites: Long = 0L
    private var failedWrites: Long = 0L

    fun getTimingStats(): HalTimingStats = synchronized(lock) {
        HalTimingStats(
            lastWriteMs = lastWriteMs,
            avgWriteMs = if (totalWrites > 0L) totalWriteMs / totalWrites.toDouble() else 0.0,
            totalWrites = totalWrites,
            failedWrites = failedWrites,
        )
    }

    fun resetTimingStats() = synchronized(lock) {
        lastWriteMs = 0.0
        totalWriteMs = 0.0
        totalWrites = 0L
        failedWrites = 0L
    }

    fun gridForSinglePhysicalLed(ledIndex: Int, level: Int = 255): IntArray {
        val out = IntArray(GRID_CELLS)
        val clampedIdx = ledIndex.coerceIn(0, PHYSICAL_COORDS.lastIndex)
        val (r, c) = PHYSICAL_COORDS[clampedIdx]
        out[r * GRID_SIZE + c] = level.coerceIn(0, 255)
        return out
    }

    fun isValidCell(row: Int, col: Int): Boolean {
        if (row !in 0 until GRID_SIZE || col !in 0 until GRID_SIZE) return false
        val trim = ROW_TRIMS[row]
        return col >= trim && col < GRID_SIZE - trim
    }

    fun gridToPhysical(grid169: IntArray, brightnessScale: Float = 1f): IntArray {
        val out = IntArray(PHYSICAL_LEDS)
        var idx = 0
        val scale = brightnessScale.coerceIn(0f, 1f)
        for (r in 0 until GRID_SIZE) {
            val trim = ROW_TRIMS[r]
            for (c in trim until (GRID_SIZE - trim)) {
                val raw = if (r * GRID_SIZE + c < grid169.size) grid169[r * GRID_SIZE + c] else 0
                out[idx++] = (raw.coerceIn(0, 255) * scale).toInt().coerceIn(0, 255)
            }
        }
        return out
    }

    private fun getService(name: String): IBinder? {
        return try {
            val sm = Class.forName("android.os.ServiceManager")
            val m = sm.getMethod("getService", String::class.java)
            m.invoke(null, name) as? IBinder
        } catch (t: Throwable) {
            Log.w(TAG, "ServiceManager.getService($name) failed: ${t.message}")
            null
        }
    }

    private fun matrixBinder(): IBinder? {
        val cur = cachedMatrixBinder
        if (cur != null && cur.isBinderAlive) return cur
        val fresh = getService(MATRIX_SVC)
        cachedMatrixBinder = fresh
        return fresh
    }

    private fun redBinder(): IBinder? {
        val cur = cachedRedBinder
        if (cur != null && cur.isBinderAlive) return cur
        val fresh = getService(RED_SVC)
        cachedRedBinder = fresh
        return fresh
    }

    fun isMatrixAvailable(): Boolean = synchronized(lock) {
        val b = matrixBinder() ?: return false
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(MATRIX_DESC)
            if (!b.transact(TX_MATRIX_IS_AVAILABLE, data, reply, 0)) return false
            reply.readException()
            reply.readBoolean()
        } catch (t: Throwable) {
            Log.w(TAG, "isAvailable failed: ${t.message}")
            false
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    fun getPixelCount(): Int = synchronized(lock) {
        val b = matrixBinder() ?: return PHYSICAL_LEDS
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(MATRIX_DESC)
            if (!b.transact(TX_MATRIX_GET_PIXEL_COUNT, data, reply, 0)) return PHYSICAL_LEDS
            reply.readException()
            val cnt = reply.readInt()
            if (cnt > 0) cachedPixelCount = cnt
            cachedPixelCount
        } catch (t: Throwable) {
            PHYSICAL_LEDS
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    fun setAlwaysOn(enabled: Boolean): Boolean = synchronized(lock) {
        val b = matrixBinder() ?: return false
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(MATRIX_DESC)
            data.writeBoolean(enabled)
            if (!b.transact(TX_MATRIX_SET_ALWAYS_ON, data, reply, 0)) return false
            reply.readException()
            true
        } catch (t: Throwable) {
            Log.w(TAG, "setAlwaysOn failed: ${t.message}")
            false
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    fun setSolidBrightness(level: Int): Boolean = synchronized(lock) {
        val b = matrixBinder() ?: return false
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(MATRIX_DESC)
            data.writeInt(level.coerceIn(0, 255))
            if (!b.transact(TX_MATRIX_SET_SOLID_BRIGHTNESS, data, reply, 0)) return false
            reply.readException()
            true
        } catch (t: Throwable) {
            Log.w(TAG, "setSolidBrightness failed: ${t.message}")
            false
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    fun sendGridFrame(grid169: IntArray, brightnessScale: Float = 1f): Boolean = synchronized(lock) {
        val b = matrixBinder()
        if (b == null) {
            failedWrites++
            return false
        }
        val payload = if (cachedPixelCount == GRID_CELLS) {
            IntArray(GRID_CELLS) { i ->
                (grid169.getOrElse(i) { 0 }.coerceIn(0, 255) * brightnessScale.coerceIn(0f, 1f))
                    .toInt().coerceIn(0, 255)
            }
        } else {
            gridToPhysical(grid169, brightnessScale)
        }
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        val startNs = System.nanoTime()
        try {
            data.writeInterfaceToken(MATRIX_DESC)
            data.writeIntArray(payload)
            if (!b.transact(TX_MATRIX_SET_FRAME, data, reply, 0)) {
                failedWrites++
                return false
            }
            reply.readException()
            val elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0
            lastWriteMs = elapsedMs
            totalWriteMs += elapsedMs
            totalWrites++
            true
        } catch (t: Throwable) {
            Log.w(TAG, "setFrame failed: ${t.message}")
            cachedMatrixBinder = null
            failedWrites++
            false
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    fun clearMatrix(): Boolean = setSolidBrightness(0)

    fun isRedLedSupported(): Boolean = synchronized(lock) {
        val b = redBinder() ?: return false
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(RED_DESC)
            if (!b.transact(TX_RED_IS_SUPPORTED, data, reply, 0)) return false
            reply.readException()
            reply.readBoolean()
        } catch (t: Throwable) {
            false
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    fun setRedLed(level: Int): Boolean = synchronized(lock) {
        val b = redBinder() ?: return false
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(RED_DESC)
            data.writeInt(level.coerceIn(0, 255))
            if (!b.transact(TX_RED_SET_BRIGHTNESS, data, reply, 0)) return false
            reply.readException()
            true
        } catch (t: Throwable) {
            Log.w(TAG, "setRedLed failed: ${t.message}")
            cachedRedBinder = null
            false
        } finally {
            data.recycle()
            reply.recycle()
        }
    }
}
