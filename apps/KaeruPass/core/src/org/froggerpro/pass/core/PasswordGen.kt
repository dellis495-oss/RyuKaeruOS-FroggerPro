// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Offline CSPRNG password / diceware passphrase generator and entropy estimator.
package org.froggerpro.pass.core

import java.security.SecureRandom
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.round

object PasswordGen {
    private const val LOWER = "abcdefghijklmnopqrstuvwxyz"
    private const val UPPER = "ABCDEFGHIJKLMNOPQRSTUVWXYZ"
    private const val DIGITS = "0123456789"
    private const val SYMBOLS = "!@#\$%^&*()-_=+[]{};:,.?/"
    val AMBIGUOUS: Set<Char> = setOf('0', 'O', '1', 'l', 'I', '|', '`', '\'', '"')

    private val WORDS = listOf(
        "anchor", "arrow", "ashen", "atlas", "badge", "basin", "blade", "bloom",
        "bravo", "briar", "brook", "cairn", "cedar", "chain", "chalk", "cinder",
        "cipher", "cliff", "clock", "cloud", "cobalt", "comet", "coral", "crane",
        "crest", "crow", "crypt", "dawn", "delta", "drift", "dune", "ember",
        "epoch", "fable", "falcon", "ferry", "field", "flint", "forge", "frost",
        "ghost", "glade", "glass", "grain", "grove", "guard", "harbor", "haven",
        "hawk", "heath", "helm", "heron", "hollow", "index", "iron", "ivory",
        "jade", "juniper", "kaeru", "katana", "keel", "kernel", "lantern", "latch",
        "ledge", "linen", "lotus", "lunar", "maple", "marsh", "meadow", "merit",
        "mesa", "metal", "mist", "moss", "nexus", "night", "north", "nova",
        "obsidian", "ochre", "olive", "onyx", "orbit", "otter", "oxide", "panel",
        "path", "pebble", "phase", "pilot", "pine", "pivot", "plume", "prism",
        "pulse", "quartz", "quiet", "quiver", "radar", "raven", "reed", "relay",
        "ridge", "river", "ronin", "rowan", "sable", "sage", "scale", "scout",
        "shard", "shell", "shield", "shore", "signal", "slate", "smoke", "solar",
        "spark", "spire", "spruce", "steel", "stone", "storm", "stream", "summit",
        "swift", "talon", "tempo", "thistle", "thorn", "tidal", "timber", "token",
        "torch", "tower", "trace", "trail", "umber", "unity", "vale", "vapor",
        "vault", "vector", "verge", "vigor", "viper", "visor", "watch", "wave",
        "willow", "winter", "wren", "zenith", "zephyr", "zinc", "zone", "amber",
    )

    private val rng = SecureRandom()

    fun generatePassword(length: Int = 20, symbols: Boolean = true, avoidAmbiguous: Boolean = true): Pair<String, Double> {
        val len = length.coerceIn(8, 128)
        val rawPool = LOWER + UPPER + DIGITS + if (symbols) SYMBOLS else ""
        val pool = if (avoidAmbiguous) rawPool.filterNot { it in AMBIGUOUS } else rawPool
        val out = buildString(len) {
            repeat(len) { append(pool[rng.nextInt(pool.length)]) }
        }
        val bits = len * (ln(pool.length.toDouble()) / ln(2.0))
        return out to bits
    }

    fun generateDiceware(words: Int = 8, separator: String = "-"): Pair<String, Double> {
        val count = words.coerceIn(3, 12)
        val phrase = (0 until count).joinToString(separator) { WORDS[rng.nextInt(WORDS.size)] }
        val bits = count * (ln(WORDS.size.toDouble()) / ln(2.0))
        return phrase to bits
    }

    /** A guess for text a person made up. A generated secret has its exact bits: use [tier] with those. */
    fun estimateEntropy(password: String): Pair<Double, String> {
        if (password.isEmpty()) return 0.0 to "Empty"
        var pool = 0
        if (password.any { it.isLowerCase() }) pool += 26
        if (password.any { it.isUpperCase() }) pool += 26
        if (password.any { it.isDigit() }) pool += 10
        if (password.any { !it.isLetterOrDigit() }) pool += 32
        if (pool < 10) pool = 10
        val unique = password.toSet().size
        val uniqueFactor = min(1.0, unique.toDouble() / min(password.length, 16).coerceAtLeast(1) + 0.25)
        var bits = password.length * (ln(pool.toDouble()) / ln(2.0)) * uniqueFactor
        if (unique <= 2) bits = min(bits, 12.0)
        return (round(bits * 10.0) / 10.0) to tier(bits)
    }

    fun tier(bits: Double): String = when {
        bits < 28.0 -> "Weak"
        bits < 45.0 -> "Fair"
        bits < 64.0 -> "Good"
        bits < 84.0 -> "Strong"
        else -> "Very Strong"
    }
}
