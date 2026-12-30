// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Cross-OS GF(256) Shamir Secret Sharing (M-of-N recovery split, KSS1).
// Field: Rijndael / AES GF(2^8) with irreducible polynomial 0x11B.
// Byte-for-byte compatible with Python nethunter-ryu/apps/lib/kaeru_shamir.py.
package org.froggerpro.pass.core

import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

data class ShamirShare(
    val setId: String,
    val threshold: Int,
    val total: Int,
    val index: Int,
    val sha256Prefix: String,
    val data: ByteArray,
) {
    fun encode(): String {
        ShamirSplit.validateParams(threshold, total)
        require(index in 1..total) { "Share index out of range: $index" }
        require(ShamirSplit.HEX8_RE.matches(setId)) { "set_id must be 8 lowercase hex chars" }
        require(ShamirSplit.HEX8_RE.matches(sha256Prefix)) { "sha256_prefix must be 8 lowercase hex chars" }
        require(data.size in ShamirSplit.MIN_SECRET_LEN..ShamirSplit.MAX_SECRET_LEN) {
            "Share byte length out of range: ${data.size}"
        }
        val b64 = Base64.getUrlEncoder().withoutPadding().encodeToString(data)
        return "${ShamirSplit.MAGIC}|$setId|$threshold-$total|$index|$sha256Prefix|$b64"
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ShamirShare) return false
        return setId == other.setId && threshold == other.threshold && total == other.total &&
            index == other.index && sha256Prefix == other.sha256Prefix && data.contentEquals(other.data)
    }

    override fun hashCode(): Int {
        var r = setId.hashCode()
        r = 31 * r + threshold
        r = 31 * r + total
        r = 31 * r + index
        r = 31 * r + sha256Prefix.hashCode()
        r = 31 * r + data.contentHashCode()
        return r
    }
}

object ShamirSplit {
    const val MAGIC = "KSS1"
    const val MIN_THRESHOLD = 2
    const val MAX_TOTAL = 16
    const val MIN_SECRET_LEN = 1
    const val MAX_SECRET_LEN = 4096
    private const val FIELD_POLY = 0x1B

    internal val HEX8_RE = Regex("^[0-9a-f]{8}$")
    private val POS_INT_RE = Regex("^[1-9][0-9]{0,2}$")
    private val B64URL_RE = Regex("^[A-Za-z0-9_-]+$")
    private val rng = SecureRandom()

    internal fun validateParams(threshold: Int, total: Int) {
        require(threshold >= MIN_THRESHOLD) { "Threshold must be >= $MIN_THRESHOLD" }
        require(total <= MAX_TOTAL) { "Total shares must be <= $MAX_TOTAL" }
        require(threshold <= total) { "Threshold must be <= total shares" }
    }

    /** Branchless multiplication in GF(2^8) mod 0x11B. */
    internal fun gfMul(a: Int, b: Int): Int {
        var res = 0
        var x = a and 0xFF
        var y = b and 0xFF
        for (i in 0 until 8) {
            res = res xor (x * (y and 1))
            x = ((x shl 1) and 0xFF) xor (FIELD_POLY * ((x ushr 7) and 1))
            y = y ushr 1
        }
        return res and 0xFF
    }

    private fun gfPow(base: Int, exp: Int): Int {
        var res = 1
        var b = base and 0xFF
        var e = exp
        while (e > 0) {
            if ((e and 1) != 0) res = gfMul(res, b)
            b = gfMul(b, b)
            e = e ushr 1
        }
        return res
    }

    internal fun gfInv(a: Int): Int {
        val x = a and 0xFF
        require(x != 0) { "Division by zero in GF(256)" }
        return gfPow(x, 254)
    }

    private fun sha256Prefix(secret: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(secret)
        return buildString(8) {
            for (i in 0 until 4) {
                append("%02x".format(digest[i].toInt() and 0xFF))
            }
        }
    }

    private fun evalPoly(coeffs: IntArray, x: Int): Int {
        var acc = 0
        for (i in coeffs.lastIndex downTo 0) {
            acc = gfMul(acc, x) xor (coeffs[i] and 0xFF)
        }
        return acc
    }

    private fun lagrangeEval(xs: IntArray, ys: IntArray, xTarget: Int): Int {
        var acc = 0
        val n = xs.size
        for (i in 0 until n) {
            val xi = xs[i]
            val yi = ys[i]
            var num = 1
            var den = 1
            for (j in 0 until n) {
                if (i == j) continue
                val xj = xs[j]
                num = gfMul(num, xTarget xor xj)
                den = gfMul(den, xi xor xj)
            }
            require(den != 0) { "Duplicate share index encountered during interpolation" }
            val basis = gfMul(num, gfInv(den))
            acc = acc xor gfMul(yi, basis)
        }
        return acc
    }

    /**
     * Deterministically splits [secret] using explicit [coeffs] (length `secret.size * (threshold - 1)`,
     * row-major per secret byte). Intended strictly for cross-OS test vectors.
     */
    fun splitDeterministic(
        secret: ByteArray,
        threshold: Int,
        total: Int,
        setIdHex: String,
        coeffs: ByteArray,
    ): List<String> {
        validateParams(threshold, total)
        require(secret.size in MIN_SECRET_LEN..MAX_SECRET_LEN) {
            "Secret length must be $MIN_SECRET_LEN..$MAX_SECRET_LEN bytes"
        }
        val sid = setIdHex.lowercase()
        require(HEX8_RE.matches(sid)) { "set_id_hex must be 8 lowercase hex characters" }
        val deg = threshold - 1
        val need = secret.size * deg
        require(coeffs.size == need) { "coeffs must be exactly $need bytes" }

        val prefix = sha256Prefix(secret)
        val shareBufs = Array(total) { ByteArray(secret.size) }
        val poly = IntArray(threshold)
        return try {
            for (bIdx in secret.indices) {
                poly[0] = secret[bIdx].toInt() and 0xFF
                val base = bIdx * deg
                for (cIdx in 0 until deg) {
                    poly[cIdx + 1] = coeffs[base + cIdx].toInt() and 0xFF
                }
                for (sIdx in 1..total) {
                    shareBufs[sIdx - 1][bIdx] = evalPoly(poly, sIdx).toByte()
                }
            }
            (1..total).map { sIdx ->
                ShamirShare(sid, threshold, total, sIdx, prefix, shareBufs[sIdx - 1].copyOf()).encode()
            }
        } finally {
            poly.fill(0)
            shareBufs.forEach { it.fill(0) }
        }
    }

    /** Splits [secret] into [total] KSS1 shares requiring [threshold] shares to reconstruct. */
    fun split(secret: ByteArray, threshold: Int, total: Int): List<String> {
        validateParams(threshold, total)
        require(secret.size in MIN_SECRET_LEN..MAX_SECRET_LEN) {
            "Secret length must be $MIN_SECRET_LEN..$MAX_SECRET_LEN bytes"
        }
        val setIdBytes = ByteArray(4)
        val coeffs = ByteArray(secret.size * (threshold - 1))
        return try {
            rng.nextBytes(setIdBytes)
            rng.nextBytes(coeffs)
            val setIdHex = setIdBytes.joinToString("") { "%02x".format(it.toInt() and 0xFF) }
            splitDeterministic(secret, threshold, total, setIdHex, coeffs)
        } finally {
            setIdBytes.fill(0)
            coeffs.fill(0)
        }
    }

    fun splitText(secret: String, threshold: Int, total: Int): List<String> {
        val bytes = secret.toByteArray(StandardCharsets.UTF_8)
        return try {
            split(bytes, threshold, total)
        } finally {
            bytes.fill(0)
        }
    }

    fun parseShare(shareStr: String): ShamirShare {
        val raw = shareStr.trim()
        val parts = raw.split('|')
        require(parts.size == 6 && parts[0] == MAGIC) { "Malformed KSS1 share format" }
        val setId = parts[1]
        val ttStr = parts[2]
        val idxStr = parts[3]
        val shaPrefix = parts[4]
        val b64 = parts[5]

        require(HEX8_RE.matches(setId)) { "Invalid KSS1 set_id" }
        require(HEX8_RE.matches(shaPrefix)) { "Invalid KSS1 sha256 prefix" }
        val dash = ttStr.indexOf('-')
        require(dash > 0 && ttStr.indexOf('-', dash + 1) < 0) { "Invalid KSS1 threshold-total field" }
        val tStr = ttStr.substring(0, dash)
        val nStr = ttStr.substring(dash + 1)
        require(POS_INT_RE.matches(tStr) && POS_INT_RE.matches(nStr)) { "Invalid KSS1 threshold or total integer" }
        require(POS_INT_RE.matches(idxStr)) { "Invalid KSS1 share index" }

        val threshold = tStr.toInt()
        val total = nStr.toInt()
        val index = idxStr.toInt()
        validateParams(threshold, total)
        require(index in 1..total) { "Share index out of bounds: $index" }
        require(B64URL_RE.matches(b64)) { "Share payload is not valid unpadded base64url" }
        require(b64.length % 4 != 1) { "Invalid unpadded base64url length" }

        val data = Base64.getUrlDecoder().decode(b64)
        val canonical = Base64.getUrlEncoder().withoutPadding().encodeToString(data)
        require(canonical == b64) { "Non-canonical base64url share encoding" }
        require(data.size in MIN_SECRET_LEN..MAX_SECRET_LEN) { "Share payload length out of bounds: ${data.size}" }
        return ShamirShare(setId, threshold, total, index, shaPrefix, data)
    }

    /** Reconstructs the secret bytes from `>= threshold` valid KSS1 shares, failing closed on any mismatch. */
    fun combine(shares: List<String>): ByteArray {
        require(shares.isNotEmpty()) { "No shares provided" }
        val parsed = shares.map { parseShare(it) }
        val ref = parsed[0]
        val seen = HashSet<Int>(parsed.size)
        for (sh in parsed) {
            require(sh.setId == ref.setId) { "Shares belong to different set_ids" }
            require(sh.threshold == ref.threshold && sh.total == ref.total) { "Mismatched threshold/total across shares" }
            require(sh.sha256Prefix == ref.sha256Prefix) { "Mismatched sha256 prefix across shares" }
            require(sh.data.size == ref.data.size) { "Mismatched share payload lengths" }
            require(seen.add(sh.index)) { "Duplicate share index: ${sh.index}" }
        }
        require(parsed.size >= ref.threshold) { "Need at least ${ref.threshold} shares, got ${parsed.size}" }

        val selected = parsed.subList(0, ref.threshold)
        val extras = parsed.subList(ref.threshold, parsed.size)
        val xs = IntArray(selected.size) { selected[it].index }
        val ys = IntArray(selected.size)
        val out = ByteArray(ref.data.size)
        return try {
            for (bIdx in out.indices) {
                for (i in selected.indices) {
                    ys[i] = selected[i].data[bIdx].toInt() and 0xFF
                }
                out[bIdx] = lagrangeEval(xs, ys, 0).toByte()
                for (ex in extras) {
                    val expected = ex.data[bIdx].toInt() and 0xFF
                    require(lagrangeEval(xs, ys, ex.index) == expected) { "Inconsistent extra share detected" }
                }
            }
            val gotPrefix = sha256Prefix(out)
            require(gotPrefix == ref.sha256Prefix) { "Reconstructed secret failed SHA-256 prefix verification" }
            out.copyOf()
        } finally {
            ys.fill(0)
            out.fill(0)
            parsed.forEach { it.data.fill(0) }
        }
    }

    fun combineText(shares: List<String>): String {
        val raw = combine(shares)
        return try {
            String(raw, StandardCharsets.UTF_8)
        } finally {
            raw.fill(0)
        }
    }
}
