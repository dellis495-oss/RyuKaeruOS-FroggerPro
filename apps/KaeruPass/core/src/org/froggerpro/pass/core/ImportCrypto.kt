// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// What Android's crypto library lacks and other password managers' files need: scrypt (RFC 7914),
// Argon2 (RFC 9106), ChaCha20 (RFC 8439) and Salsa20. Only used to read imports, never to write a vault.
package org.froggerpro.pass.core

import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

internal fun le32(v: Int) = byteArrayOf(v.toByte(), (v ushr 8).toByte(), (v ushr 16).toByte(), (v ushr 24).toByte())
internal fun le64(v: Long) = ByteArray(8) { (v ushr (8 * it)).toByte() }
internal fun int32(b: ByteArray, at: Int) =
    (b[at].toInt() and 255) or ((b[at + 1].toInt() and 255) shl 8) or ((b[at + 2].toInt() and 255) shl 16) or ((b[at + 3].toInt() and 255) shl 24)
internal fun int64(b: ByteArray, at: Int) = (int32(b, at).toLong() and 0xFFFFFFFFL) or (int32(b, at + 4).toLong() shl 32)

internal object Scrypt {
    fun derive(password: ByteArray, salt: ByteArray, n: Int, r: Int, p: Int, length: Int): ByteArray {
        require(n > 1 && n and (n - 1) == 0 && r in 1..64 && p in 1..16 && 128L * n * r <= MAX_MEMORY) { "Unusual key settings in this file" }
        val b = pbkdf2(password, salt, p * 128 * r)
        val words = 32 * r
        val v = IntArray(n * words)
        val x = IntArray(words)
        val y = IntArray(words)
        for (lane in 0 until p) {
            val base = lane * 128 * r
            for (i in 0 until words) x[i] = int32(b, base + 4 * i)
            for (i in 0 until n) { x.copyInto(v, i * words); mix(x, y, r) }
            repeat(n) {
                val j = (x[words - 16] and (n - 1)) * words
                for (k in 0 until words) x[k] = x[k] xor v[j + k]
                mix(x, y, r)
            }
            for (i in 0 until words) le32(x[i]).copyInto(b, base + 4 * i)
        }
        return pbkdf2(password, b, length)
    }

    /** One round of PBKDF2-HMAC-SHA256. */
    private fun pbkdf2(password: ByteArray, salt: ByteArray, length: Int): ByteArray {
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(password, "HmacSHA256")) }
        val out = ByteArray(length)
        var at = 0
        var block = 1
        while (at < length) {
            mac.update(salt)
            val h = mac.doFinal(le32(Integer.reverseBytes(block++)))
            h.copyInto(out, at, 0, minOf(h.size, length - at))
            at += h.size
        }
        return out
    }

    private fun mix(b: IntArray, y: IntArray, r: Int) {
        val x = b.copyOfRange(b.size - 16, b.size)
        for (i in 0 until 2 * r) {
            for (k in 0 until 16) x[k] = x[k] xor b[i * 16 + k]
            Salsa.core(x, 8)
            x.copyInto(y, (i / 2 + (i and 1) * r) * 16)
        }
        y.copyInto(b)
    }

    private const val MAX_MEMORY = 256L * 1024 * 1024
}

internal object Salsa {
    /** Adds the mixed words to [x] in place. */
    fun core(x: IntArray, rounds: Int) {
        val s = x.copyOf()
        fun q(a: Int, b: Int, c: Int, d: Int) {
            s[b] = s[b] xor (s[a] + s[d]).rotateLeft(7)
            s[c] = s[c] xor (s[b] + s[a]).rotateLeft(9)
            s[d] = s[d] xor (s[c] + s[b]).rotateLeft(13)
            s[a] = s[a] xor (s[d] + s[c]).rotateLeft(18)
        }
        repeat(rounds / 2) {
            q(0, 4, 8, 12); q(5, 9, 13, 1); q(10, 14, 2, 6); q(15, 3, 7, 11)
            q(0, 1, 2, 3); q(5, 6, 7, 4); q(10, 11, 8, 9); q(15, 12, 13, 14)
        }
        for (i in 0 until 16) x[i] += s[i]
    }
}

/** A key stream that continues where the last call stopped. */
internal class KeyStream(private val block: (Long) -> IntArray) {
    private var counter = 0L
    private var buffer = ByteArray(0)
    private var used = 0

    fun apply(data: ByteArray): ByteArray = ByteArray(data.size) {
        if (used == buffer.size) {
            val w = block(counter++)
            buffer = ByteArray(64) { i -> (w[i / 4] ushr (8 * (i % 4))).toByte() }
            used = 0
        }
        (data[it].toInt() xor buffer[used++].toInt()).toByte()
    }

    companion object {
        private val SIGMA = intArrayOf(0x61707865, 0x3320646e, 0x79622d32, 0x6b206574)

        fun salsa20(key: ByteArray, nonce: ByteArray): KeyStream {
            require(key.size == 32 && nonce.size == 8)
            return KeyStream { n ->
                IntArray(16).also { s ->
                    for (i in 0 until 4) { s[i * 5] = SIGMA[i]; s[1 + i] = int32(key, 4 * i); s[11 + i] = int32(key, 16 + 4 * i) }
                    s[6] = int32(nonce, 0); s[7] = int32(nonce, 4); s[8] = n.toInt(); s[9] = (n ushr 32).toInt()
                    Salsa.core(s, 20)
                }
            }
        }

        fun chacha20(key: ByteArray, nonce: ByteArray): KeyStream {
            require(key.size == 32 && nonce.size == 12)
            return KeyStream { n ->
                val s = IntArray(16)
                for (i in 0 until 4) s[i] = SIGMA[i]
                for (i in 0 until 8) s[4 + i] = int32(key, 4 * i)
                s[12] = n.toInt()
                for (i in 0 until 3) s[13 + i] = int32(nonce, 4 * i)
                val x = s.copyOf()
                fun q(a: Int, b: Int, c: Int, d: Int) {
                    x[a] += x[b]; x[d] = (x[d] xor x[a]).rotateLeft(16)
                    x[c] += x[d]; x[b] = (x[b] xor x[c]).rotateLeft(12)
                    x[a] += x[b]; x[d] = (x[d] xor x[a]).rotateLeft(8)
                    x[c] += x[d]; x[b] = (x[b] xor x[c]).rotateLeft(7)
                }
                repeat(10) {
                    q(0, 4, 8, 12); q(1, 5, 9, 13); q(2, 6, 10, 14); q(3, 7, 11, 15)
                    q(0, 5, 10, 15); q(1, 6, 11, 12); q(2, 7, 8, 13); q(3, 4, 9, 14)
                }
                IntArray(16) { x[it] + s[it] }
            }
        }
    }
}

internal object Blake2b {
    private val IV = longArrayOf(
        0x6a09e667f3bcc908L, -0x4498517a7b3558c5L, 0x3c6ef372fe94f82bL, -0x5ab00ac5a0e2c90fL,
        0x510e527fade682d1L, -0x64fa9773d4c193e1L, 0x1f83d9abfb41bd6bL, 0x5be0cd19137e2179L,
    )
    private val SIGMA = arrayOf(
        intArrayOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15), intArrayOf(14, 10, 4, 8, 9, 15, 13, 6, 1, 12, 0, 2, 11, 7, 5, 3),
        intArrayOf(11, 8, 12, 0, 5, 2, 15, 13, 10, 14, 3, 6, 7, 1, 9, 4), intArrayOf(7, 9, 3, 1, 13, 12, 11, 14, 2, 6, 5, 10, 4, 0, 15, 8),
        intArrayOf(9, 0, 5, 7, 2, 4, 10, 15, 14, 1, 11, 12, 6, 8, 3, 13), intArrayOf(2, 12, 6, 10, 0, 11, 8, 3, 4, 13, 7, 5, 15, 14, 1, 9),
        intArrayOf(12, 5, 1, 15, 14, 13, 4, 10, 0, 7, 6, 3, 9, 2, 8, 11), intArrayOf(13, 11, 7, 14, 12, 1, 3, 9, 5, 0, 15, 4, 8, 6, 2, 10),
        intArrayOf(6, 15, 14, 9, 11, 3, 0, 8, 12, 2, 13, 7, 1, 4, 10, 5), intArrayOf(10, 2, 8, 4, 7, 6, 1, 5, 15, 11, 9, 14, 3, 12, 13, 0),
    )

    fun hash(data: ByteArray, size: Int): ByteArray {
        val h = IV.copyOf()
        h[0] = h[0] xor (0x01010000L or size.toLong())
        val m = LongArray(16)
        val v = LongArray(16)
        val blocks = maxOf(1, (data.size + 127) / 128)
        for (b in 0 until blocks) {
            val last = b == blocks - 1
            val part = ByteArray(128)
            data.copyInto(part, 0, b * 128, if (last) data.size else (b + 1) * 128)
            for (i in 0 until 16) m[i] = int64(part, 8 * i)
            h.copyInto(v)
            IV.copyInto(v, 8)
            v[12] = v[12] xor (if (last) data.size.toLong() else (b + 1) * 128L)
            if (last) v[14] = v[14].inv()
            for (round in 0 until 12) {
                val s = SIGMA[round % 10]
                fun g(a: Int, b2: Int, c: Int, d: Int, i: Int) {
                    v[a] += v[b2] + m[s[i]]; v[d] = (v[d] xor v[a]).rotateRight(32)
                    v[c] += v[d]; v[b2] = (v[b2] xor v[c]).rotateRight(24)
                    v[a] += v[b2] + m[s[i + 1]]; v[d] = (v[d] xor v[a]).rotateRight(16)
                    v[c] += v[d]; v[b2] = (v[b2] xor v[c]).rotateRight(63)
                }
                g(0, 4, 8, 12, 0); g(1, 5, 9, 13, 2); g(2, 6, 10, 14, 4); g(3, 7, 11, 15, 6)
                g(0, 5, 10, 15, 8); g(1, 6, 11, 12, 10); g(2, 7, 8, 13, 12); g(3, 4, 9, 14, 14)
            }
            for (i in 0 until 8) h[i] = h[i] xor v[i] xor v[i + 8]
        }
        return ByteArray(size) { (h[it / 8] ushr (8 * (it % 8))).toByte() }
    }
}

internal object Argon2 {
    const val D = 0
    const val ID = 2
    private const val WORDS = 128
    private const val MAX_KIB = 256L * 1024

    fun derive(
        type: Int, password: ByteArray, salt: ByteArray, iterations: Long, memoryKib: Long, lanes: Int, version: Int,
        secret: ByteArray = ByteArray(0), extra: ByteArray = ByteArray(0), length: Int = 32,
    ): ByteArray {
        require(type == D || type == ID) { "Unknown Argon2 kind" }
        require(version == 0x10 || version == 0x13) { "Unknown Argon2 version" }
        require(lanes in 1..64 && iterations in 1..10_000 && memoryKib >= 8L * lanes) { "Unusual key settings in this file" }
        require(memoryKib <= MAX_KIB) { "This file needs ${memoryKib / 1024} MB of memory to open, more than a phone app gets. Lower it in KeePass first." }
        val t = iterations.toInt()
        val segment = (memoryKib / (4 * lanes)).toInt()
        val q = segment * 4
        val total = q * lanes
        val h0 = Blake2b.hash(
            le32(lanes) + le32(length) + le32(memoryKib.toInt()) + le32(t) + le32(version) + le32(type) +
                le32(password.size) + password + le32(salt.size) + salt + le32(secret.size) + secret + le32(extra.size) + extra, 64)
        val mem = LongArray(total * WORDS)
        for (l in 0 until lanes) for (c in 0..1) {
            val b = long(h0 + le32(c) + le32(l), 1024)
            for (i in 0 until WORDS) mem[(l * q + c) * WORDS + i] = int64(b, 8 * i)
        }
        val r = LongArray(WORDS)
        val z = LongArray(WORDS)
        val address = LongArray(WORDS)
        val input = LongArray(WORDS)
        val zero = LongArray(WORDS)
        for (pass in 0 until t) for (slice in 0 until 4) for (l in 0 until lanes) {
            val fixed = type == ID && pass == 0 && slice < 2
            if (fixed) {
                input.fill(0)
                input[0] = pass.toLong(); input[1] = l.toLong(); input[2] = slice.toLong()
                input[3] = total.toLong(); input[4] = t.toLong(); input[5] = type.toLong()
            }
            val first = if (pass == 0 && slice == 0) 2 else 0
            for (i in first until segment) {
                if (fixed && (i == first || i % WORDS == 0)) {
                    input[6]++
                    fill(zero, 0, input, 0, address, 0, r, z, false)
                    fill(zero, 0, address, 0, address, 0, r, z, false)
                }
                val col = slice * segment + i
                val prev = l * q + (if (col == 0) q - 1 else col - 1)
                val rand = if (fixed) address[i % WORDS] else mem[prev * WORDS]
                val refLane = if (pass == 0 && slice == 0) l else ((rand ushr 32) % lanes).toInt()
                val same = refLane == l
                val done = if (pass == 0) slice * segment else q - segment
                val area = (if (same) done + i - 1 else if (i == 0) done - 1 else done).toLong()
                val j1 = rand and 0xFFFFFFFFL
                val back = (area * ((j1 * j1) ushr 32)) ushr 32
                val start = if (pass == 0 || slice == 3) 0 else (slice + 1) * segment
                val ref = refLane * q + ((start + area - 1 - back) % q).toInt()
                fill(mem, prev * WORDS, mem, ref * WORDS, mem, (l * q + col) * WORDS, r, z, pass > 0 && version == 0x13)
            }
        }
        val end = LongArray(WORDS)
        for (l in 0 until lanes) for (i in 0 until WORDS) end[i] = end[i] xor mem[(l * q + q - 1) * WORDS + i]
        mem.fill(0)
        return long(ByteArray(1024) { (end[it / 8] ushr (8 * (it % 8))).toByte() }, length)
    }

    /** Blake2b with any output size. */
    private fun long(data: ByteArray, size: Int): ByteArray {
        val start = le32(size) + data
        if (size <= 64) return Blake2b.hash(start, size)
        val out = ByteArray(size)
        var v = Blake2b.hash(start, 64)
        var at = 0
        while (size - at > 64) {
            v.copyInto(out, at, 0, 32)
            at += 32
            v = Blake2b.hash(v, minOf(64, size - at))
        }
        v.copyInto(out, at)
        return out
    }

    private fun fill(a: LongArray, ao: Int, b: LongArray, bo: Int, out: LongArray, oo: Int, r: LongArray, z: LongArray, xor: Boolean) {
        for (i in 0 until WORDS) { r[i] = a[ao + i] xor b[bo + i]; z[i] = r[i] }
        for (i in 0 until 8) {
            val o = 16 * i
            round(z, o, o + 1, o + 2, o + 3, o + 4, o + 5, o + 6, o + 7, o + 8, o + 9, o + 10, o + 11, o + 12, o + 13, o + 14, o + 15)
        }
        for (i in 0 until 8) {
            val o = 2 * i
            round(z, o, o + 1, o + 16, o + 17, o + 32, o + 33, o + 48, o + 49, o + 64, o + 65, o + 80, o + 81, o + 96, o + 97, o + 112, o + 113)
        }
        if (xor) for (i in 0 until WORDS) out[oo + i] = out[oo + i] xor r[i] xor z[i]
        else for (i in 0 until WORDS) out[oo + i] = r[i] xor z[i]
    }

    private fun round(v: LongArray, a: Int, b: Int, c: Int, d: Int, e: Int, f: Int, g: Int, h: Int, i: Int, j: Int, k: Int, l: Int, m: Int, n: Int, o: Int, p: Int) {
        mix(v, a, e, i, m); mix(v, b, f, j, n); mix(v, c, g, k, o); mix(v, d, h, l, p)
        mix(v, a, f, k, p); mix(v, b, g, l, m); mix(v, c, h, i, n); mix(v, d, e, j, o)
    }

    private fun mul(x: Long, y: Long) = x + y + 2 * (x and 0xFFFFFFFFL) * (y and 0xFFFFFFFFL)

    private fun mix(v: LongArray, a: Int, b: Int, c: Int, d: Int) {
        v[a] = mul(v[a], v[b]); v[d] = (v[d] xor v[a]).rotateRight(32)
        v[c] = mul(v[c], v[d]); v[b] = (v[b] xor v[c]).rotateRight(24)
        v[a] = mul(v[a], v[b]); v[d] = (v[d] xor v[a]).rotateRight(16)
        v[c] = mul(v[c], v[d]); v[b] = (v[b] xor v[c]).rotateRight(63)
    }
}
