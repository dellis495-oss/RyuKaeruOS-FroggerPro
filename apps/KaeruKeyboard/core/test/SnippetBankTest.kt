// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.keyboard.core

private fun assertSnipEq(expected: Any?, actual: Any?, msg: String) {
    if (expected != actual) throw AssertionError("$msg: expected=$expected actual=$actual")
}

private fun assertSnipTrue(cond: Boolean, msg: String) {
    if (!cond) throw AssertionError("Assertion failed: $msg")
}

object SnippetBankTest {
    fun builtInCategoriesNonEmpty() {
        assertSnipTrue(SnippetBank.snippetsFor(SnippetCategory.SHELL).size >= 8, "shell snippets")
        assertSnipTrue(SnippetBank.snippetsFor(SnippetCategory.GIT_DEV).size >= 8, "git/dev snippets")
        assertSnipTrue(SnippetBank.snippetsFor(SnippetCategory.REGEX_SQL).size >= 6, "regex/sql snippets")
    }

    fun dicewareWordlistHas256UniqueWords() {
        assertSnipEq(256, SnippetBank.DICEWARE_WORDS.size, "256 diceware words")
        assertSnipEq(256, SnippetBank.DICEWARE_WORDS.toSet().size, "all diceware words unique")
    }

    fun generatorsFormatAndConstraints() {
        val fixedTime = { 1_797_346_800L } // 2026-12-15T15:00:00Z
        assertSnipEq("2026-12-15T15:00:00Z", SnippetBank.generate(GeneratorKind.ISO_TIMESTAMP, nowEpochSeconds = fixedTime), "iso timestamp")
        assertSnipEq("1797346800", SnippetBank.generate(GeneratorKind.UNIX_EPOCH, nowEpochSeconds = fixedTime), "unix epoch")

        val uuid = SnippetBank.generate(GeneratorKind.UUID_V4)
        assertSnipTrue(
            Regex("""^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$""").matches(uuid),
            "valid uuid v4: $uuid",
        )

        val pw = SnippetBank.generate(GeneratorKind.PASSWORD_20)
        assertSnipEq(20, pw.length, "password length 20")
        assertSnipTrue(pw.any { it in 'A'..'Z' }, "pw has upper")
        assertSnipTrue(pw.any { it in 'a'..'z' }, "pw has lower")
        assertSnipTrue(pw.any { it in '0'..'9' }, "pw has digit")
        assertSnipTrue(pw.any { !it.isLetterOrDigit() }, "pw has symbol")

        val phrase = SnippetBank.generate(GeneratorKind.PASSPHRASE_4W)
        val words = phrase.split('-')
        assertSnipEq(4, words.size, "4-word passphrase")
        assertSnipTrue(words.all { it in SnippetBank.DICEWARE_WORDS }, "all words in diceware list")

        val hex = SnippetBank.generate(GeneratorKind.HEX_TOKEN_32)
        assertSnipTrue(Regex("""^[0-9a-f]{32}$""").matches(hex), "32-char hex token: $hex")
    }

    fun userSnippetCodecRoundTrip() {
        val original = listOf(
            Snippet("Multiline\tSQL", "SELECT *\nFROM logs\nWHERE msg = 'ok';", SnippetCategory.MY_SNIPPETS, "id-1"),
            Snippet("UTF-8 🐸", "echo \"Ryū Kaeru\"", SnippetCategory.MY_SNIPPETS, "id-2"),
        )
        val encoded = SnippetBank.encodeUserSnippets(original)
        val decoded = SnippetBank.decodeUserSnippets(encoded)
        assertSnipEq(original, decoded, "user snippet codec roundtrip")
        assertSnipEq(emptyList<Snippet>(), SnippetBank.decodeUserSnippets(null), "null decode")
        assertSnipEq(emptyList<Snippet>(), SnippetBank.decodeUserSnippets("corrupt-line"), "corrupt skipped")
    }
}

fun main() {
    SnippetBankTest.builtInCategoriesNonEmpty()
    SnippetBankTest.dicewareWordlistHas256UniqueWords()
    SnippetBankTest.generatorsFormatAndConstraints()
    SnippetBankTest.userSnippetCodecRoundTrip()
}
