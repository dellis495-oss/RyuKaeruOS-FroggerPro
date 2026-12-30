// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.pass.core

import java.nio.charset.StandardCharsets

private val PYTHON_KSS1_SHARES = listOf(
    "KSS1|a1b2c3d4|3-5|1|70268a8b|bVISsA6-VV7yGYI4QE1CmQbGTF5WdufrIA",
    "KSS1|a1b2c3d4|3-5|2|70268a8b|gDwZxng9brOpOsSO4A6vol2oap4NGNywlg",
    "KSS1|a1b2c3d4|3-5|3|70268a8b|vxd-PRfmSZh2USPVzzWISSJDTaUiQzvbSQ",
    "KSS1|a1b2c3d4|3-5|4|70268a8b|a78T0WIsGZS6rPfVA77MvXQHToo5fYdVMA",
    "KSS1|a1b2c3d4|3-5|5|70268a8b|VJR0Kg33Pr9lxxCOLIXrVgvsabEWJmA-7w",
)

fun main() {
    // 1. GF(256) field axioms (AES polynomial 0x11B)
    check(ShamirSplit.gfMul(0x57, 0x83) == 0xC1)
    check(ShamirSplit.gfMul(0x57, 0x13) == 0xFE)
    for (a in 1..255) {
        check(ShamirSplit.gfMul(a, ShamirSplit.gfInv(a)) == 1)
    }
    check(runCatching { ShamirSplit.gfInv(0) }.isFailure)

    // 2. Exact byte-for-byte cross-OS parity with Python kaeru_shamir.py
    val secret = "RyuKaeru-recovery-key-".toByteArray(StandardCharsets.UTF_8) +
        byteArrayOf(0x00, 0x80.toByte(), 0xFF.toByte())
    val coeffs = ByteArray(secret.size * 2) { i -> ((i * 37 + 13) and 0xFF).toByte() }
    val generated = ShamirSplit.splitDeterministic(secret, 3, 5, "a1b2c3d4", coeffs)
    check(generated == PYTHON_KSS1_SHARES) { "Python<->Kotlin KSS1 vector mismatch:\n$generated\nvs\n$PYTHON_KSS1_SHARES" }

    // 3. All 3-of-5 combinations and full 5-of-5 reconstruct exact secret
    for (i in 0 until 5) {
        for (j in i + 1 until 5) {
            for (k in j + 1 until 5) {
                val rec = ShamirSplit.combine(listOf(PYTHON_KSS1_SHARES[i], PYTHON_KSS1_SHARES[j], PYTHON_KSS1_SHARES[k]))
                check(rec.contentEquals(secret)) { "Combo ($i,$j,$k) mismatch" }
            }
        }
    }
    check(ShamirSplit.combine(PYTHON_KSS1_SHARES).contentEquals(secret))

    // 4. Insufficient shares fail closed
    check(runCatching { ShamirSplit.combine(PYTHON_KSS1_SHARES.take(2)) }.isFailure)

    // 5. Random split/combine across bounds + UTF-8 text + min/max sizes
    for ((t, n) in listOf(2 to 2, 2 to 5, 3 to 5, 5 to 16, 16 to 16)) {
        val sh = ShamirSplit.split("field-secret-payload".toByteArray(StandardCharsets.UTF_8), t, n)
        check(sh.size == n)
        check(String(ShamirSplit.combine(sh.take(t)), StandardCharsets.UTF_8) == "field-secret-payload")
        check(String(ShamirSplit.combine(sh.takeLast(t)), StandardCharsets.UTF_8) == "field-secret-payload")
    }
    val txt = "kaeru-日本語-passphrase"
    val tsh = ShamirSplit.splitText(txt, 2, 3)
    check(ShamirSplit.combineText(listOf(tsh[0], tsh[2])) == txt)

    val big = ByteArray(4096) { (it and 0xFF).toByte() }
    check(ShamirSplit.combine(ShamirSplit.split(big, 2, 3).take(2)).contentEquals(big))
    check(ShamirSplit.combine(ShamirSplit.split(byteArrayOf(0x42), 2, 2)).contentEquals(byteArrayOf(0x42)))

    // 6. Bounds, duplicates, mixed sets, tamper, padding, leading zeros rejected
    for ((bt, bn) in listOf(1 to 3, 0 to 3, 4 to 3, 2 to 17, 17 to 17)) {
        check(runCatching { ShamirSplit.split(byteArrayOf(1), bt, bn) }.isFailure)
    }
    check(runCatching { ShamirSplit.split(ByteArray(0), 2, 3) }.isFailure)
    check(runCatching { ShamirSplit.split(ByteArray(4097), 2, 3) }.isFailure)

    val sa = ShamirSplit.split("secret-alpha-123".toByteArray(StandardCharsets.UTF_8), 2, 3)
    val sb = ShamirSplit.split("secret-bravo-456".toByteArray(StandardCharsets.UTF_8), 2, 3)
    check(runCatching { ShamirSplit.combine(listOf(sa[0], sa[0])) }.isFailure) { "duplicate" }
    check(runCatching { ShamirSplit.combine(listOf(sa[0], sb[1])) }.isFailure) { "mixed set_id" }

    val p = ShamirSplit.parseShare(sa[1])
    val badData = p.data.copyOf().also { it[0] = (it[0].toInt() xor 1).toByte() }
    val tampered = ShamirShare(p.setId, p.threshold, p.total, p.index, p.sha256Prefix, badData).encode()
    check(runCatching { ShamirSplit.combine(listOf(sa[0], tampered)) }.isFailure) { "tampered SHA-256" }
    check(runCatching { ShamirSplit.combine(listOf(sa[0], sa[2], tampered)) }.isFailure) { "inconsistent extra" }
    check(runCatching { ShamirSplit.parseShare(sa[0] + "=") }.isFailure) { "padding rejected" }
    val badIdx = sa[0].split('|').toMutableList().apply { set(3, "01") }.joinToString("|")
    check(runCatching { ShamirSplit.parseShare(badIdx) }.isFailure) { "leading zero rejected" }
    check(runCatching { ShamirSplit.parseShare(sa[0].replace("KSS1|", "KSS2|")) }.isFailure) { "bad magic" }

    println("ALL KaeruPass ShamirSplit checks passed (byte-for-byte Python<->Kotlin KSS1 verified)")
}
