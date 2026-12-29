// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.keyboard.core

private fun check(cond: Boolean, msg: String) {
    if (!cond) throw AssertionError(msg)
}

private fun seqRng(): (Int) -> Int {
    var i = 0
    return { bound -> (i++ * 7 + 3) % bound }
}

fun main() {
    // 1. Strong password includes all classes and matches requested length.
    val sec = SecretGen.strongPassword(length = 24, includeSymbols = true, nextInt = seqRng())
    check(sec.kind == SecretKind.PASSWORD, "expected PASSWORD kind")
    check(sec.value.length == 24, "expected length 24, got ${sec.value.length}")
    check(sec.value.any { it.isLowerCase() }, "missing lowercase")
    check(sec.value.any { it.isUpperCase() }, "missing uppercase")
    check(sec.value.any { it.isDigit() }, "missing digit")
    check(sec.value.any { "!@#%^&*-_=+?".contains(it) }, "missing symbol")
    check(sec.entropyBits > 120.0, "expected entropy > 120, got ${sec.entropyBits}")
    check(sec.strengthLabel == "Tactical", "expected Tactical strength")

    // 2. Clamps short lengths and can omit symbols.
    val noSym = SecretGen.strongPassword(length = 4, includeSymbols = false, nextInt = seqRng())
    check(noSym.value.length == 12, "expected clamped length 12, got ${noSym.value.length}")
    check(noSym.value.none { "!@#%^&*-_=+?".contains(it) }, "unexpected symbol present")

    // 3. Passphrase uses unique 256-word list and exact separator.
    check(SecretGen.WORDLIST.size == 256, "expected 256 words")
    check(SecretGen.WORDLIST.toSet().size == 256, "duplicate words in WORDLIST")
    val phrase = SecretGen.passphrase(words = 5, separator = "-", nextInt = seqRng())
    val parts = phrase.value.split("-")
    check(parts.size == 5, "expected 5 words")
    check(parts.all { it in SecretGen.WORDLIST }, "word missing from WORDLIST")
    check(kotlin.math.abs(phrase.entropyBits - 40.0) < 0.01, "expected 40.0 bits entropy")

    // 4. PIN and hex token formats.
    val pin = SecretGen.pin(digits = 6, nextInt = seqRng())
    check(pin.value.length == 6 && pin.value.all { it.isDigit() }, "invalid 6-digit PIN: ${pin.value}")
    check(pin.value.toSet().size > 2, "PIN too repetitive: ${pin.value}")

    val tok = SecretGen.hexToken(bytes = 16, nextInt = seqRng())
    check(tok.value.length == 32 && tok.value.all { it in '0'..'9' || it in 'a'..'f' }, "invalid hex token")
    check(kotlin.math.abs(tok.entropyBits - 128.0) < 0.01, "expected 128.0 bits entropy")

    // 5. ClipHistory burn countdown tracks remaining ms and fraction cleanly.
    var tNs = 1_000_000_000L
    val hist = ClipHistory(max = 5, now = { tNs }, initialTtl = ClipTtl.ONE_MIN)
    check(hist.nextExpiryMs() == null, "empty history should have null expiry")
    check(hist.nextExpiryFraction() == 0f, "empty history should have 0f fraction")

    hist.offer("secret-token", sensitive = false, locked = false, passwordField = false)
    val startRem = hist.burnRemainingMs("secret-token")
    check(startRem != null && startRem in 59_000L..60_001L, "unexpected start remaining: $startRem")
    check(hist.nextExpiryFraction() > 0.98f, "expected near-full fraction at t=0")

    tNs += 30_000_000_000L
    val halfRem = hist.burnRemainingMs("secret-token")
    check(halfRem != null && ClipHistory.formatCountdown(halfRem) == "30s", "expected 30s, got ${ClipHistory.formatCountdown(halfRem)}")
    check(kotlin.math.abs(hist.burnFractionFor("secret-token") - 0.5f) < 0.03f, "expected ~0.5 fraction")

    check(hist.togglePin("secret-token"), "pin should return true")
    check(hist.burnRemainingMs("secret-token") == null, "pinned clip should not burn")
    check(ClipHistory.formatCountdown(null) == "∞", "null remaining should format as infinity")
    check(hist.nextExpiryFraction() == 0f, "pinned-only history should have 0f fraction")

    check(!hist.togglePin("secret-token"), "unpin should return false")
    tNs += 31_000_000_000L
    check(hist.items().isEmpty(), "expired clip should be evicted")

    println("PASS SecretGenTest")
}
