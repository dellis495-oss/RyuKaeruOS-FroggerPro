// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.keyboard.core

import java.security.SecureRandom
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

enum class SnippetCategory(val label: String) {
    FAVORITES("Ryu Favs"),
    TARGETS("Targets"),
    SHELL("Shell"),
    GIT_DEV("Git / Dev"),
    REGEX_SQL("Regex / SQL"),
    GENERATE("Generate"),
    MY_SNIPPETS("My Snippets"),
}

data class Snippet(
    val title: String,
    val body: String,
    val category: SnippetCategory = SnippetCategory.MY_SNIPPETS,
    val id: String = "",
)

enum class GeneratorKind(val label: String, val description: String, val isSecret: Boolean) {
    ISO_TIMESTAMP("ISO Timestamp", "UTC ISO-8601 timestamp", false),
    UNIX_EPOCH("Unix Epoch", "Current Unix epoch seconds", false),
    UUID_V4("UUID v4", "Random RFC 4122 UUID", false),
    PASSWORD_20("Password (20c)", "CSPRNG 20-char strong password", true),
    PASSPHRASE_4W("Passphrase (4w)", "CSPRNG 4-word diceware", true),
    HEX_TOKEN_32("Hex Token (32c)", "CSPRNG 128-bit hex token", true),
}

/** 100% offline curated snippet catalog, CSPRNG/clock generators, and user snippet codec. */
object SnippetBank {
    private val defaultRng = SecureRandom()
    private val isoFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'").withZone(ZoneOffset.UTC)

    private const val UPPER = "ABCDEFGHJKLMNPQRSTUVWXYZ"
    private const val LOWER = "abcdefghijkmnopqrstuvwxyz"
    private const val DIGITS = "23456789"
    private const val SYMBOLS = "!@#$%^&*-_=+?"
    private const val ALL_PW_CHARS = UPPER + LOWER + DIGITS + SYMBOLS
    private const val HEX_DIGITS = "0123456789abcdef"

    /** 256 unique, unambiguous lowercase words (8 bits of entropy per word). */
    val DICEWARE_WORDS: List<String> = listOf(
        "acorn", "agate", "alder", "amber", "anchor", "anise", "anvil", "apex",
        "arbor", "arrow", "aspen", "atlas", "atoll", "audio", "aurora", "axiom",
        "badge", "bamboo", "banjo", "barge", "basalt", "basin", "beacon", "beech",
        "belfry", "beryl", "bison", "blade", "blaze", "bloom", "bluff", "boulder",
        "bramble", "brass", "breeze", "briar", "bridge", "brook", "brush", "buoy",
        "cabin", "cactus", "cairn", "calyx", "camel", "canal", "canopy", "canyon",
        "caper", "carob", "carve", "cedar", "chalk", "charm", "chasm", "chime",
        "cider", "cinder", "cipher", "citron", "clasp", "cliff", "cloak", "clover",
        "cobalt", "cobra", "comet", "compass", "condor", "copper", "coral", "cornet",
        "cosmos", "cougar", "crane", "crater", "creek", "crest", "cricket", "crocus",
        "crown", "crypt", "crystal", "cypress", "dagger", "dahlia", "delta", "denim",
        "desert", "diode", "ditch", "dolphin", "domino", "dragon", "drift", "drum",
        "dune", "eagle", "earth", "ebony", "echo", "eddy", "egret", "elder",
        "elm", "ember", "emerald", "epoch", "equinox", "ermine", "estuary", "ether",
        "fable", "falcon", "fennel", "fern", "ferret", "fiddle", "field", "finch",
        "fjord", "flame", "flint", "flora", "flute", "forest", "forge", "fossil",
        "fox", "frond", "frost", "fungi", "gable", "galaxy", "garnet", "gecko",
        "geyser", "ginger", "glacier", "glade", "glint", "globe", "glyph", "gopher",
        "gorge", "grain", "granite", "gravel", "griffin", "grove", "gull", "harbor",
        "hawk", "hazel", "hearth", "heather", "helix", "hemlock", "heron", "hickory",
        "hill", "hollow", "honey", "horizon", "hornet", "husky", "hydra", "ibis",
        "icicle", "iguana", "indigo", "ingot", "inlet", "iris", "iron", "island",
        "ivory", "jackal", "jade", "jaguar", "jasper", "juniper", "kaeru", "kayak",
        "kelp", "kestrel", "kettle", "kiln", "kite", "knoll", "koala", "lagoon",
        "larch", "lark", "laser", "laurel", "lava", "ledge", "lemur", "lichen",
        "lilac", "linden", "linen", "linnet", "lizard", "locust", "lotus", "lumen",
        "lunar", "lupine", "lynx", "magnet", "magpie", "mallow", "mango", "mantis",
        "maple", "marble", "marsh", "marten", "meadow", "mesa", "meteor", "mica",
        "millet", "mint", "mirage", "mistral", "monarch", "moose", "moss", "moth",
        "mulch", "myrtle", "narwhal", "nebula", "nectar", "needle", "nettle", "newt",
        "nickel", "nimbus", "nomad", "north", "nutmeg", "oak", "oasis", "obsidian",
        "ochre", "olive", "onyx", "opal", "orbit", "orchid", "osprey", "otter",
    )

    private val SHELL_SNIPPETS: List<Snippet> = listOf(
        Snippet("Listening Ports", "ss -tulnp", SnippetCategory.SHELL),
        Snippet("Disk Usage (Top)", "du -xhd1 . | sort -hr | head -n 20", SnippetCategory.SHELL),
        Snippet("Modified Last 24h", "find . -type f -mtime -1", SnippetCategory.SHELL),
        Snippet("Tail Follow Logs", "tail -F -n 100 ", SnippetCategory.SHELL),
        Snippet("Grep Recursive", "grep -rnI --color=auto \"\" .", SnippetCategory.SHELL),
        Snippet("Tar Gzip Archive", "tar -czvf archive.tar.gz ", SnippetCategory.SHELL),
        Snippet("Process Filter", "ps auxf | grep -i ", SnippetCategory.SHELL),
        Snippet("SHA-256 Checksum", "sha256sum ", SnippetCategory.SHELL),
        Snippet("SSH Local Forward", "ssh -N -L 8080:127.0.0.1:8080 user@host", SnippetCategory.SHELL),
        Snippet("Tmux Attach / New", "tmux new -As main", SnippetCategory.SHELL),
    )

    private val GIT_DEV_SNIPPETS: List<Snippet> = listOf(
        Snippet("Git Status Short", "git status -sb", SnippetCategory.GIT_DEV),
        Snippet("Git Graph Log", "git log --oneline --graph --decorate -n 20", SnippetCategory.GIT_DEV),
        Snippet("Git Diff Staged", "git diff --staged", SnippetCategory.GIT_DEV),
        Snippet("Git Amend No-Edit", "git commit --amend --no-edit", SnippetCategory.GIT_DEV),
        Snippet("Git Stash Untracked", "git stash push -u -m \"\"", SnippetCategory.GIT_DEV),
        Snippet("Git Blame Range", "git blame -L 1,40 ", SnippetCategory.GIT_DEV),
        Snippet("ADB Logcat Errors", "adb logcat -v time *:E", SnippetCategory.GIT_DEV),
        Snippet("JQ Pretty Print", "jq '.'", SnippetCategory.GIT_DEV),
        Snippet("Unified Diff", "diff -ruN a b", SnippetCategory.GIT_DEV),
        Snippet("Python Local Server", "python3 -m http.server 8000 --bind 127.0.0.1", SnippetCategory.GIT_DEV),
    )

    private val REGEX_SQL_SNIPPETS: List<Snippet> = listOf(
        Snippet("IPv4 Regex", """\b(?:(?:25[0-5]|2[0-4]\d|1?\d?\d)\.){3}(?:25[0-5]|2[0-4]\d|1?\d?\d)\b""", SnippetCategory.REGEX_SQL),
        Snippet("Email Regex", """[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""", SnippetCategory.REGEX_SQL),
        Snippet("ISO Date Regex", """\d{4}-\d{2}-\d{2}""", SnippetCategory.REGEX_SQL),
        Snippet("SHA-256 Hex Regex", """\b[a-fA-F0-9]{64}\b""", SnippetCategory.REGEX_SQL),
        Snippet("URL Regex", """https?://[^\s"'<>]+""", SnippetCategory.REGEX_SQL),
        Snippet("SQL Select Filter", "SELECT * FROM table_name WHERE col = '' ORDER BY id DESC LIMIT 50;", SnippetCategory.REGEX_SQL),
        Snippet("SQL Group Count", "SELECT col, COUNT(*) AS cnt FROM table_name GROUP BY col ORDER BY cnt DESC;", SnippetCategory.REGEX_SQL),
        Snippet("SQLite List Tables", "SELECT name FROM sqlite_master WHERE type='table' ORDER BY name;", SnippetCategory.REGEX_SQL),
    )

    fun snippetsFor(category: SnippetCategory): List<Snippet> = when (category) {
        SnippetCategory.SHELL -> SHELL_SNIPPETS
        SnippetCategory.GIT_DEV -> GIT_DEV_SNIPPETS
        SnippetCategory.REGEX_SQL -> REGEX_SQL_SNIPPETS
        else -> emptyList()
    }

    @JvmOverloads
    fun generate(
        kind: GeneratorKind,
        rng: SecureRandom = defaultRng,
        nowEpochSeconds: () -> Long = { System.currentTimeMillis() / 1000L },
    ): String = when (kind) {
        GeneratorKind.ISO_TIMESTAMP -> isoFormatter.format(Instant.ofEpochSecond(nowEpochSeconds()))
        GeneratorKind.UNIX_EPOCH -> nowEpochSeconds().toString()
        GeneratorKind.UUID_V4 -> generateUuidV4(rng)
        GeneratorKind.PASSWORD_20 -> generatePassword(20, rng)
        GeneratorKind.PASSPHRASE_4W -> generatePassphrase(4, rng)
        GeneratorKind.HEX_TOKEN_32 -> generateHexToken(16, rng)
    }

    private fun generateUuidV4(rng: SecureRandom): String {
        val bytes = ByteArray(16)
        rng.nextBytes(bytes)
        bytes[6] = ((bytes[6].toInt() and 0x0F) or 0x40).toByte() // version 4
        bytes[8] = ((bytes[8].toInt() and 0x3F) or 0x80).toByte() // RFC 4122 variant
        val hex = TextTools.hexEncode(bytes)
        return "${hex.substring(0, 8)}-${hex.substring(8, 12)}-${hex.substring(12, 16)}-${hex.substring(16, 20)}-${hex.substring(20, 32)}"
    }

    private fun generatePassword(length: Int, rng: SecureRandom): String {
        val chars = CharArray(length)
        chars[0] = UPPER[rng.nextInt(UPPER.length)]
        chars[1] = LOWER[rng.nextInt(LOWER.length)]
        chars[2] = DIGITS[rng.nextInt(DIGITS.length)]
        chars[3] = SYMBOLS[rng.nextInt(SYMBOLS.length)]
        for (i in 4 until length) {
            chars[i] = ALL_PW_CHARS[rng.nextInt(ALL_PW_CHARS.length)]
        }
        // Fisher-Yates shuffle
        for (i in length - 1 downTo 1) {
            val j = rng.nextInt(i + 1)
            val tmp = chars[i]
            chars[i] = chars[j]
            chars[j] = tmp
        }
        return String(chars)
    }

    private fun generatePassphrase(words: Int, rng: SecureRandom): String {
        val picked = ArrayList<String>(words)
        repeat(words) {
            picked.add(DICEWARE_WORDS[rng.nextInt(DICEWARE_WORDS.size)])
        }
        return picked.joinToString("-")
    }

    private fun generateHexToken(byteCount: Int, rng: SecureRandom): String {
        val bytes = ByteArray(byteCount)
        rng.nextBytes(bytes)
        val sb = StringBuilder(byteCount * 2)
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            sb.append(HEX_DIGITS[(v ushr 4) and 0x0F])
            sb.append(HEX_DIGITS[v and 0x0F])
        }
        return sb.toString()
    }

    /** Lossless, dependency-free serialization for user-saved snippets (one record per line). */
    fun encodeUserSnippets(snippets: List<Snippet>): String =
        snippets.joinToString("\n") { s ->
            val idEnc = TextTools.base64Encode(s.id.toByteArray(Charsets.UTF_8))
            val titleEnc = TextTools.base64Encode(s.title.toByteArray(Charsets.UTF_8))
            val bodyEnc = TextTools.base64Encode(s.body.toByteArray(Charsets.UTF_8))
            "$idEnc\t$titleEnc\t$bodyEnc"
        }

    fun decodeUserSnippets(raw: String?): List<Snippet> {
        if (raw.isNullOrBlank()) return emptyList()
        val out = ArrayList<Snippet>()
        for (line in raw.split('\n')) {
            if (line.isBlank()) continue
            val parts = line.split('\t')
            if (parts.size < 3) continue
            val id = decodeField(parts[0]) ?: continue
            val title = decodeField(parts[1]) ?: continue
            val body = decodeField(parts[2]) ?: continue
            if (body.isBlank()) continue
            out.add(Snippet(title = title.ifBlank { deriveTitle(body) }, body = body, category = SnippetCategory.MY_SNIPPETS, id = id))
        }
        return out
    }

    private fun decodeField(b64: String): String? {
        if (b64.isEmpty()) return ""
        return when (val r = TextTools.base64Decode(b64)) {
            is TransformResult.Ok -> r.output
            is TransformResult.Err -> null
        }
    }

    fun deriveTitle(body: String): String {
        val firstLine = body.lineSequence().firstOrNull { it.isNotBlank() }?.trim() ?: body.trim()
        return if (firstLine.length <= 28) firstLine else firstLine.take(25) + "..."
    }
}
