// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Zero-dependency pure-Kotlin QR Code encoder (ISO/IEC 18004 Byte mode, EC Level L, Versions 1-6).
package org.froggerpro.dolphy

import java.nio.charset.StandardCharsets

data class QrMatrix(val size: Int, val modules: BooleanArray) {
    fun get(x: Int, y: Int): Boolean = modules[y * size + x]
}

object QrEncoder {
    // Version 1..6 capacities (Byte mode, ECC Level L): (dataCodewords, ecCodewordsPerBlock, alignmentPos)
    private data class VerSpec(val ver: Int, val dataCw: Int, val ecCw: Int, val align: IntArray)

    private val SPECS = listOf(
        VerSpec(1, 19, 7, intArrayOf()),
        VerSpec(2, 34, 10, intArrayOf(6, 18)),
        VerSpec(3, 55, 15, intArrayOf(6, 22)),
        VerSpec(4, 80, 20, intArrayOf(6, 26)),
        VerSpec(5, 108, 26, intArrayOf(6, 30)),
        VerSpec(6, 136, 18, intArrayOf(6, 34)), // V6-L uses 2 blocks of (68 data, 18 ec)
    )

    fun encode(text: String): QrMatrix? {
        val data = text.toByteArray(StandardCharsets.UTF_8)
        // Byte mode header = 4 bits mode + 8 bits len = 12 bits; terminator up to 4 bits.
        val spec = SPECS.firstOrNull { (data.size + 2) <= it.dataCw } ?: return null
        val size = 17 + 4 * spec.ver

        // 1. Build bit buffer
        val bits = mutableListOf<Int>()
        fun appendBits(value: Int, count: Int) {
            for (i in count - 1 downTo 0) bits += (value ushr i) and 1
        }
        appendBits(0b0100, 4) // Byte mode
        appendBits(data.size, 8)
        for (b in data) appendBits(b.toInt() and 0xFF, 8)
        val maxBits = spec.dataCw * 8
        appendBits(0, minOf(4, maxBits - bits.size))
        while (bits.size % 8 != 0) bits += 0
        var padToggle = false
        while (bits.size < maxBits) {
            appendBits(if (padToggle) 0x11 else 0xEC, 8)
            padToggle = !padToggle
        }

        val dataCw = ByteArray(spec.dataCw) { i ->
            var v = 0
            for (b in 0..7) v = (v shl 1) or bits[i * 8 + b]
            v.toByte()
        }

        // 2. Reed-Solomon ECC (1 block for V1..V5, 2 interleaved blocks for V6-L)
        val fullCodewords = if (spec.ver < 6) {
            dataCw + rsEncode(dataCw, spec.ecCw)
        } else {
            val b1 = dataCw.copyOfRange(0, 68)
            val b2 = dataCw.copyOfRange(68, 136)
            val e1 = rsEncode(b1, spec.ecCw)
            val e2 = rsEncode(b2, spec.ecCw)
            val out = ByteArray(dataCw.size + e1.size + e2.size)
            var idx = 0
            for (i in 0 until 68) {
                out[idx++] = b1[i]
                out[idx++] = b2[i]
            }
            for (i in 0 until spec.ecCw) {
                out[idx++] = e1[i]
                out[idx++] = e2[i]
            }
            out
        }

        // 3. Place function patterns
        val grid = BooleanArray(size * size)
        val isFunc = BooleanArray(size * size)
        fun setFunc(x: Int, y: Int, dark: Boolean) {
            if (x in 0 until size && y in 0 until size) {
                grid[y * size + x] = dark
                isFunc[y * size + x] = true
            }
        }

        // Finder patterns + separators
        fun drawFinder(cx: Int, cy: Int) {
            for (dy in -4..4) {
                for (dx in -4..4) {
                    val dist = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
                    setFunc(cx + dx, cy + dy, dist != 2 && dist != 4)
                }
            }
        }
        drawFinder(3, 3)
        drawFinder(size - 4, 3)
        drawFinder(3, size - 4)

        // Timing patterns
        for (i in 8 until size - 8) {
            setFunc(i, 6, i % 2 == 0)
            setFunc(6, i, i % 2 == 0)
        }

        // Alignment pattern (bottom-right for V2..V6)
        if (spec.align.size >= 2) {
            val c = spec.align[1]
            for (dy in -2..2) {
                for (dx in -2..2) {
                    val d = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
                    setFunc(c + dx, c + dy, d != 1)
                }
            }
        }

        // Reserve format info areas + dark module
        for (i in 0..8) {
            if (!isFunc[8 * size + i]) setFunc(i, 8, false)
            if (!isFunc[i * size + 8]) setFunc(8, i, false)
        }
        for (i in 0..7) {
            setFunc(size - 1 - i, 8, false)
            setFunc(8, size - 1 - i, false)
        }
        setFunc(8, size - 8, true)

        // 4. Zigzag data placement with mask pattern 0 ((row + col) % 2 == 0)
        var bitIdx = 0
        val totalBits = fullCodewords.size * 8
        var x = size - 1
        var upward = true
        while (x > 0) {
            if (x == 6) x--
            for (step in 0 until size) {
                val y = if (upward) size - 1 - step else step
                for (dx in 0..1) {
                    val xx = x - dx
                    if (!isFunc[y * size + xx]) {
                        val bit = if (bitIdx < totalBits) {
                            ((fullCodewords[bitIdx / 8].toInt() ushr (7 - (bitIdx % 8))) and 1) == 1
                        } else false
                        bitIdx++
                        val masked = if ((y + xx) % 2 == 0) !bit else bit
                        grid[y * size + xx] = masked
                    }
                }
            }
            x -= 2
            upward = !upward
        }

        // 5. Write format info for EC Level L (01) + Mask 0 (000) -> 15-bit BCH + XOR 0x5412 = 0x77C4
        val fmt = 0x77C4
        for (i in 0..5) setFunc(8, i, ((fmt ushr i) and 1) == 1)
        setFunc(8, 7, ((fmt ushr 6) and 1) == 1)
        setFunc(8, 8, ((fmt ushr 7) and 1) == 1)
        setFunc(7, 8, ((fmt ushr 8) and 1) == 1)
        for (i in 9..14) setFunc(14 - i, 8, ((fmt ushr i) and 1) == 1)
        for (i in 0..7) setFunc(size - 1 - i, 8, ((fmt ushr i) and 1) == 1)
        for (i in 8..14) setFunc(8, size - 15 + i, ((fmt ushr i) and 1) == 1)

        return QrMatrix(size, grid)
    }

    private fun gfMul(a: Int, b: Int): Int {
        var x = a
        var y = b
        var r = 0
        while (y != 0) {
            if ((y and 1) != 0) r = r xor x
            x = x shl 1
            if ((x and 0x100) != 0) x = x xor 0x11D
            y = y ushr 1
        }
        return r
    }

    private fun rsGenerator(degree: Int): IntArray {
        var poly = intArrayOf(1)
        var root = 1
        for (i in 0 until degree) {
            val next = IntArray(poly.size + 1)
            for (j in poly.indices) {
                next[j] = next[j] xor poly[j]
                next[j + 1] = next[j + 1] xor gfMul(poly[j], root)
            }
            poly = next
            root = gfMul(root, 2)
        }
        return poly
    }

    private fun rsEncode(data: ByteArray, ecCount: Int): ByteArray {
        val gen = rsGenerator(ecCount)
        val rem = IntArray(ecCount)
        for (b in data) {
            val factor = (b.toInt() and 0xFF) xor rem[0]
            System.arraycopy(rem, 1, rem, 0, ecCount - 1)
            rem[ecCount - 1] = 0
            for (j in 0 until ecCount) {
                rem[j] = rem[j] xor gfMul(gen[j + 1], factor)
            }
        }
        return ByteArray(ecCount) { rem[it].toByte() }
    }
}
