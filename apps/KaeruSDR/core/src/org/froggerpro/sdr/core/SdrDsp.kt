// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Pure-Kotlin radix-2 Cooley-Tukey FFT + Hann window + dBFS PSD + peak detector + waterfall ring.
package org.froggerpro.sdr.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

data class Peak(
    val freqHz: Double,
    val powerDb: Float,
    val snrDb: Float,
    val binIndex: Int,
)

class WaterfallBuffer(val width: Int, val rows: Int = 64) {
    private val ring = ArrayDeque<FloatArray>(rows)

    fun push(binsDb: FloatArray) {
        val row = if (binsDb.size == width) {
            binsDb.clone()
        } else {
            FloatArray(width) { i ->
                val src = if (binsDb.isEmpty()) 0 else (i.toLong() * (binsDb.size - 1) / (width - 1).coerceAtLeast(1)).toInt()
                binsDb.getOrElse(src) { -95f }
            }
        }
        ring.addFirst(row)
        while (ring.size > rows) ring.removeLast()
    }

    fun matrix(): List<FloatArray> = ring.toList()
}

object SdrDsp {
    /** Decode interleaved unsigned 8-bit IQ bytes (rtl_sdr / rtl_tcp) into FloatArray [re0, im0, ...]. */
    fun parseU8Iq(raw: ByteArray): Pair<FloatArray, FloatArray> {
        val pairs = raw.size / 2
        val re = FloatArray(pairs)
        val im = FloatArray(pairs)
        for (i in 0 until pairs) {
            re[i] = ((raw[i * 2].toInt() and 0xFF) - 127.5f) / 127.5f
            im[i] = ((raw[i * 2 + 1].toInt() and 0xFF) - 127.5f) / 127.5f
        }
        return re to im
    }

    /** Deterministic offline synthetic IQ generator with noise floor, carriers, and pulsing burst. */
    fun generateSyntheticIq(
        numSamples: Int = 512,
        sampleRateHz: Double = 2_048_000.0,
        frameIndex: Int = 0,
        seed: Int = 42,
    ): Pair<FloatArray, FloatArray> {
        val rng = Random(seed + frameIndex)
        val re = FloatArray(numSamples)
        val im = FloatArray(numSamples)
        val carriers = listOf(
            0.0 to 0.14,
            -0.24 * sampleRateHz to 0.08,
            0.18 * sampleRateHz to (0.11 + 0.05 * sin(frameIndex * 0.35)),
            0.33 * sampleRateHz to 0.04,
        )
        val burstOn = (frameIndex % 4) in 1..2
        val burstOff = -0.09 * sampleRateHz + 0.02 * sampleRateHz * sin(frameIndex * 0.4)
        for (i in 0 until numSamples) {
            val t = i.toDouble() / sampleRateHz
            // Approximate small Gaussian noise via sum of uniforms
            var r = ((rng.nextDouble() - 0.5) + (rng.nextDouble() - 0.5)) * 0.005
            var q = ((rng.nextDouble() - 0.5) + (rng.nextDouble() - 0.5)) * 0.005
            for ((off, amp) in carriers) {
                val ph = 2.0 * PI * off * t + frameIndex * 0.7
                r += amp * cos(ph)
                q += amp * sin(ph)
            }
            if (burstOn) {
                val env = 0.5 * (1.0 - cos(2.0 * PI * i / (numSamples - 1).coerceAtLeast(1)))
                val ph = 2.0 * PI * burstOff * t
                r += 0.09 * env * cos(ph)
                q += 0.09 * env * sin(ph)
            }
            re[i] = r.toFloat()
            im[i] = q.toFloat()
        }
        return re to im
    }

    /** In-place iterative radix-2 Cooley-Tukey FFT. */
    fun fftRadix2(re: FloatArray, im: FloatArray) {
        val n = re.size
        require(n > 0 && n == im.size && (n and (n - 1)) == 0) { "FFT size must be power of 2" }
        // Bit-reversal permutation
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while ((j and bit) != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }
        // Butterfly stages
        var len = 2
        while (len <= n) {
            val ang = -2.0 * PI / len
            val wlenRe = cos(ang).toFloat()
            val wlenIm = sin(ang).toFloat()
            val half = len shr 1
            var i = 0
            while (i < n) {
                var wRe = 1f
                var wIm = 0f
                for (k in 0 until half) {
                    val uRe = re[i + k]
                    val uIm = im[i + k]
                    val vRe = re[i + k + half] * wRe - im[i + k + half] * wIm
                    val vIm = re[i + k + half] * wIm + im[i + k + half] * wRe
                    re[i + k] = uRe + vRe
                    im[i + k] = uIm + vIm
                    re[i + k + half] = uRe - vRe
                    im[i + k + half] = uIm - vIm
                    val nwRe = wRe * wlenRe - wIm * wlenIm
                    wIm = wRe * wlenIm + wIm * wlenRe
                    wRe = nwRe
                }
                i += len
            }
            len = len shl 1
        }
    }

    /** Hann-windowed, fftshifted power spectral density in dBFS clamped to [-120, 0]. */
    fun computePsdDb(iqRe: FloatArray, iqIm: FloatArray, fftSize: Int = 512): FloatArray {
        require(fftSize > 0 && (fftSize and (fftSize - 1)) == 0) { "fftSize must be power of 2" }
        val re = FloatArray(fftSize)
        val im = FloatArray(fftSize)
        val take = min(min(iqRe.size, iqIm.size), fftSize)
        var winSum = 0.0
        for (i in 0 until fftSize) {
            val w = if (fftSize > 1) 0.5 * (1.0 - cos(2.0 * PI * i / (fftSize - 1))) else 1.0
            winSum += w
            if (i < take) {
                re[i] = (iqRe[i] * w).toFloat()
                im[i] = (iqIm[i] * w).toFloat()
            }
        }
        fftRadix2(re, im)
        val norm = winSum.coerceAtLeast(1e-9)     // a full-scale carrier reads 0 dBFS
        val half = fftSize / 2
        val psd = FloatArray(fftSize)
        for (i in 0 until fftSize) {
            val shifted = (i + half) % fftSize
            val mag = hypot(re[shifted].toDouble(), im[shifted].toDouble()) / norm
            val db = 20.0 * log10(mag.coerceAtLeast(1e-6))
            psd[i] = db.coerceIn(-120.0, 0.0).toFloat()
        }
        return psd
    }

    /** Average power of all whole blocks. Steadier than one block, which is mostly random. */
    fun averagePsdDb(iqRe: FloatArray, iqIm: FloatArray, fftSize: Int = 512): FloatArray {
        val blocks = min(iqRe.size, iqIm.size) / fftSize
        if (blocks < 2) return computePsdDb(iqRe, iqIm, fftSize)
        val power = DoubleArray(fftSize)
        for (b in 0 until blocks) {
            val from = b * fftSize
            val db = computePsdDb(iqRe.copyOfRange(from, from + fftSize), iqIm.copyOfRange(from, from + fftSize), fftSize)
            for (i in power.indices) power[i] += 10.0.pow(db[i] / 10.0)
        }
        return FloatArray(fftSize) { (10.0 * log10(power[it] / blocks)).coerceIn(-120.0, 0.0).toFloat() }
    }

    fun detectPeaks(
        binsDb: FloatArray,
        centerHz: Double,
        sampleRateHz: Double,
        thresholdAboveFloorDb: Float = 10f,
        maxPeaks: Int = 8,
        minSepBins: Int = 6,
    ): List<Peak> {
        if (binsDb.size < 3) return emptyList()
        val sorted = binsDb.sortedArray()
        val floor = sorted[sorted.size / 2]
        val cutoff = floor + thresholdAboveFloorDb
        val binHz = sampleRateHz / binsDb.size
        val lowHz = centerHz - sampleRateHz / 2.0
        val candidates = ArrayList<Peak>()
        for (i in 1 until binsDb.size - 1) {
            val v = binsDb[i]
            if (v >= cutoff && v >= binsDb[i - 1] && v >= binsDb[i + 1]) {
                val pDb = ((v * 100f).roundToInt()) / 100f
                val snr = (((v - floor) * 100f).roundToInt()) / 100f
                candidates.add(Peak(lowHz + i * binHz, pDb, snr, i))
            }
        }
        candidates.sortByDescending { it.powerDb }
        val out = ArrayList<Peak>()
        for (c in candidates) {
            if (out.all { abs(it.binIndex - c.binIndex) >= minSepBins }) {
                out.add(c)
                if (out.size >= maxPeaks) break
            }
        }
        return out
    }

    fun exportSpectrumCsv(binsDb: FloatArray, centerHz: Double, sampleRateHz: Double): String = buildString {
        appendLine("freq_hz,power_dbfs")
        val low = centerHz - sampleRateHz / 2.0
        val step = sampleRateHz / binsDb.size.coerceAtLeast(1)
        for (i in binsDb.indices) {
            appendLine(String.format("%.1f,%.2f", low + i * step, binsDb[i]))
        }
    }
}
