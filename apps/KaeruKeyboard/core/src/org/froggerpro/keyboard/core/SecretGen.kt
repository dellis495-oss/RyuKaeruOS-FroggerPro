// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.keyboard.core

import java.security.SecureRandom
import kotlin.math.ln

enum class SecretKind(val label: String) {
    PASSWORD("Password"),
    PASSPHRASE("Passphrase"),
    PIN("6-Digit PIN"),
    HEX_TOKEN("Hex Token"),
}

data class GeneratedSecret(
    val kind: SecretKind,
    val value: String,
    val entropyBits: Double,
    val strengthLabel: String,
)

/**
 * Offline CSPRNG secret generator for KaeruKeyboard.
 * Uses [SecureRandom] by default; injectable [nextInt] supports deterministic unit tests.
 */
object SecretGen {
    private const val LOWER = "abcdefghijkmnopqrstuvwxyz" // omits ambiguous l
    private const val UPPER = "ABCDEFGHJKLMNPQRSTUVWXYZ"  // omits ambiguous I, O
    private const val DIGITS = "23456789"                  // omits ambiguous 0, 1
    private const val SYMBOLS = "!@#%^&*-_=+?"
    private const val FULL_DIGITS = "0123456789"
    private const val HEX = "0123456789abcdef"

    // 256 short, clear, memorable words (8.0 bits/word).
    @JvmField
    val WORDLIST: List<String> = listOf(
        "anchor", "anvil", "apex", "arch", "arrow", "ashen", "atlas", "aurora",
        "badger", "bamboo", "banner", "basalt", "beacon", "birch", "blade", "boulder",
        "breeze", "bridge", "bronze", "brook", "cairn", "canyon", "cedar", "chalk",
        "cipher", "citadel", "cliff", "cloud", "clover", "cobalt", "comet", "compass",
        "copper", "coral", "crane", "crest", "crow", "crystal", "cypress", "dagger",
        "dawn", "delta", "drift", "dune", "dusk", "eagle", "echo", "ember",
        "emerald", "epoch", "falcon", "fern", "firth", "flint", "flora", "forge",
        "fox", "frost", "gale", "gate", "gecko", "glacier", "glen", "glyph",
        "granite", "grove", "harbor", "hawk", "hazel", "hearth", "helm", "heron",
        "hollow", "horizon", "hound", "iris", "iron", "island", "ivory", "jade",
        "jasper", "jetty", "kestrel", "keel", "kelp", "kernel", "lantern", "larch",
        "lark", "laurel", "ledge", "lichen", "linen", "lotus", "lunar", "lynx",
        "mantle", "maple", "marsh", "matrix", "meadow", "mesa", "mica", "mist",
        "monolith", "moss", "moth", "nebula", "nectar", "needle", "nexus", "night",
        "north", "oak", "oasis", "obsidian", "ochre", "onyx", "opal", "orbit",
        "orchid", "osprey", "otter", "owl", "packet", "palm", "panther", "pebble",
        "peak", "petal", "pine", "pivot", "plume", "polar", "pond", "poplar",
        "prism", "pulse", "python", "quartz", "quill", "quiver", "radar", "rain",
        "raven", "reed", "reef", "relay", "ridge", "river", "robin", "ronin",
        "rook", "rose", "rowan", "rune", "sable", "sage", "sail", "salmon",
        "sand", "sapphire", "scale", "scroll", "sector", "seed", "sentinel", "shadow",
        "shard", "shield", "shore", "signal", "silver", "slate", "smoke", "snow",
        "solar", "sparrow", "spruce", "squid", "star", "steel", "stone", "storm",
        "stream", "stride", "summit", "swift", "talon", "tempo", "thistle", "thorn",
        "thrush", "tide", "timber", "token", "torch", "trail", "trench", "tundra",
        "umber", "vale", "vapor", "vault", "vector", "velvet", "vertex", "vessel",
        "vigor", "vine", "violet", "viper", "visor", "void", "wave", "weasel",
        "willow", "wind", "wing", "winter", "wolf", "wren", "yarrow", "zenith",
        "zephyr", "zero", "zinc", "alder", "amber", "aspen", "barge", "bison",
        "bough", "brine", "burrow", "canopy", "cargo", "carve", "chasm", "chord",
        "cinder", "cloak", "crag", "crater", "creek", "crown", "current", "cycle",
        "depths", "emberly", "fable", "fjord", "flare", "forgeon", "gantry", "garnet",
    )

    private val defaultRng = SecureRandom()

    private fun log2(v: Double): Double = ln(v) / ln(2.0)

    @JvmStatic
    fun strengthLabel(bits: Double): String = when {
        bits >= 96.0 -> "Tactical"
        bits >= 72.0 -> "Very Strong"
        bits >= 48.0 -> "Strong"
        bits >= 32.0 -> "Moderate"
        else -> "Short"
    }

    @JvmStatic
    @JvmOverloads
    fun generate(
        kind: SecretKind,
        nextInt: (bound: Int) -> Int = { bound -> defaultRng.nextInt(bound) },
    ): GeneratedSecret = when (kind) {
        SecretKind.PASSWORD -> strongPassword(length = 20, includeSymbols = true, nextInt = nextInt)
        SecretKind.PASSPHRASE -> passphrase(words = 5, separator = "-", nextInt = nextInt)
        SecretKind.PIN -> pin(digits = 6, nextInt = nextInt)
        SecretKind.HEX_TOKEN -> hexToken(bytes = 16, nextInt = nextInt)
    }

    @JvmStatic
    @JvmOverloads
    fun strongPassword(
        length: Int = 20,
        includeSymbols: Boolean = true,
        nextInt: (bound: Int) -> Int = { bound -> defaultRng.nextInt(bound) },
    ): GeneratedSecret {
        val len = length.coerceIn(12, 64)
        val pools = mutableListOf(LOWER, UPPER, DIGITS)
        if (includeSymbols) pools.add(SYMBOLS)
        val allChars = pools.joinToString("")

        val chars = ArrayList<Char>(len)
        // Guarantee at least one character from each enabled pool.
        for (pool in pools) chars.add(pool[nextInt(pool.length)])
        while (chars.size < len) chars.add(allChars[nextInt(allChars.length)])
        // Fisher-Yates shuffle.
        for (i in chars.lastIndex downTo 1) {
            val j = nextInt(i + 1)
            val tmp = chars[i]
            chars[i] = chars[j]
            chars[j] = tmp
        }
        val bits = len * log2(allChars.length.toDouble())
        return GeneratedSecret(SecretKind.PASSWORD, chars.joinToString(""), bits, strengthLabel(bits))
    }

    @JvmStatic
    @JvmOverloads
    fun passphrase(
        words: Int = 5,
        separator: String = "-",
        nextInt: (bound: Int) -> Int = { bound -> defaultRng.nextInt(bound) },
    ): GeneratedSecret {
        val count = words.coerceIn(3, 10)
        val picked = List(count) { WORDLIST[nextInt(WORDLIST.size)] }
        val bits = count * log2(WORDLIST.size.toDouble())
        return GeneratedSecret(SecretKind.PASSPHRASE, picked.joinToString(separator), bits, strengthLabel(bits))
    }

    @JvmStatic
    @JvmOverloads
    fun pin(
        digits: Int = 6,
        nextInt: (bound: Int) -> Int = { bound -> defaultRng.nextInt(bound) },
    ): GeneratedSecret {
        val len = digits.coerceIn(4, 12)
        var candidate = ""
        repeat(8) {
            val sb = StringBuilder(len)
            repeat(len) { sb.append(FULL_DIGITS[nextInt(FULL_DIGITS.length)]) }
            candidate = sb.toString()
            if (candidate.toSet().size > 2) return@repeat
        }
        val bits = len * log2(10.0)
        return GeneratedSecret(SecretKind.PIN, candidate, bits, strengthLabel(bits))
    }

    @JvmStatic
    @JvmOverloads
    fun hexToken(
        bytes: Int = 16,
        nextInt: (bound: Int) -> Int = { bound -> defaultRng.nextInt(bound) },
    ): GeneratedSecret {
        val n = bytes.coerceIn(8, 64)
        val sb = StringBuilder(n * 2)
        repeat(n * 2) { sb.append(HEX[nextInt(HEX.length)]) }
        val bits = n * 8.0
        return GeneratedSecret(SecretKind.HEX_TOKEN, sb.toString(), bits, strengthLabel(bits))
    }
}
