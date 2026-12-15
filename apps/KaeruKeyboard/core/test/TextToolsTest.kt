// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.keyboard.core

private fun assertToolEq(expected: Any?, actual: Any?, msg: String) {
    if (expected != actual) throw AssertionError("$msg: expected=$expected actual=$actual")
}

private fun assertOk(expected: String, res: TransformResult, msg: String) {
    when (res) {
        is TransformResult.Ok -> assertToolEq(expected, res.output, msg)
        is TransformResult.Err -> throw AssertionError("$msg: unexpected Err(${res.message})")
    }
}

private fun assertErr(res: TransformResult, msg: String) {
    if (res !is TransformResult.Err) throw AssertionError("$msg: expected Err, got $res")
}

object TextToolsTest {
    fun base64RoundTripAndErrors() {
        assertOk("aGVsbG8gd29ybGQ=", TextTools.apply(TextTransform.BASE64_ENCODE, "hello world"), "b64 enc")
        assertOk("hello world", TextTools.apply(TextTransform.BASE64_DECODE, "aGVsbG8gd29ybGQ="), "b64 dec")
        assertOk("hello world", TextTools.apply(TextTransform.BASE64_DECODE, "aGVsbG8gd29ybGQ"), "b64 unpadded dec")
        // UTF-8 multibyte
        val utf8 = "Ryū Kaeru 🐸"
        val enc = (TextTools.apply(TextTransform.BASE64_ENCODE, utf8) as TransformResult.Ok).output
        assertOk(utf8, TextTools.apply(TextTransform.BASE64_DECODE, enc), "b64 utf8 roundtrip")
        assertErr(TextTools.apply(TextTransform.BASE64_DECODE, "!!!invalid!!!"), "b64 invalid")
    }

    fun urlRoundTripAndErrors() {
        assertOk("hello%20world%26a%3D1", TextTools.apply(TextTransform.URL_ENCODE, "hello world&a=1"), "url enc")
        assertOk("hello world&a=1", TextTools.apply(TextTransform.URL_DECODE, "hello%20world%26a%3D1"), "url dec")
        assertOk("a b", TextTools.apply(TextTransform.URL_DECODE, "a+b"), "url dec plus")
        assertErr(TextTools.apply(TextTransform.URL_DECODE, "bad%2"), "url dec truncated")
        assertErr(TextTools.apply(TextTransform.URL_DECODE, "bad%ZZ"), "url dec non-hex")
    }

    fun hexRoundTripAndErrors() {
        assertOk("6b61657275", TextTools.apply(TextTransform.HEX_ENCODE, "kaeru"), "hex enc")
        assertOk("kaeru", TextTools.apply(TextTransform.HEX_DECODE, "6b61657275"), "hex dec")
        assertOk("kaeru", TextTools.apply(TextTransform.HEX_DECODE, "0x6B:61:65:72:75"), "hex dec with 0x/colons")
        assertErr(TextTools.apply(TextTransform.HEX_DECODE, "abc"), "hex odd length")
        assertErr(TextTools.apply(TextTransform.HEX_DECODE, "zzzz"), "hex invalid chars")
    }

    fun sha256KnownVector() {
        // Known NIST SHA-256("abc")
        assertOk(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            TextTools.apply(TextTransform.SHA256, "abc"),
            "sha256 abc",
        )
    }

    fun stripTrackersPreservesRealParams() {
        val dirty = "https://example.com/post?id=42&utm_source=x&fbclid=abc123&gclid=xyz&si=99&igsh=foo&page=2#top"
        assertOk(
            "https://example.com/post?id=42&page=2#top",
            TextTools.apply(TextTransform.STRIP_TRACKERS, dirty),
            "strip trackers keeps real params",
        )
        val allTrackers = "https://example.com/clean?utm_medium=social&mc_cid=123#sec"
        assertOk(
            "https://example.com/clean#sec",
            TextTools.apply(TextTransform.STRIP_TRACKERS, allTrackers),
            "strip all trackers drops question mark",
        )
        val inText = "Check https://ex.io/a?utm_campaign=q1&k=v."
        assertOk(
            "Check https://ex.io/a?k=v.",
            TextTools.apply(TextTransform.STRIP_TRACKERS, inText),
            "strip trackers inside prose",
        )
    }

    fun defangAndRefangRoundTrip() {
        val ioc = "https://malicious.example.org/path?a=1 and admin@evil.org"
        val defanged = (TextTools.apply(TextTransform.DEFANG, ioc) as TransformResult.Ok).output
        assertToolEq(
            "hxxps[://]malicious[.]example[.]org/path?a=1 and admin[@]evil[.]org",
            defanged,
            "defang",
        )
        // Idempotent defang
        assertOk(defanged, TextTools.apply(TextTransform.DEFANG, defanged), "defang idempotent")
        // Refang restores original
        assertOk(ioc, TextTools.apply(TextTransform.REFANG, defanged), "refang restores")
    }

    fun jsonPrettyMinifyAndErrors() {
        val raw = """{"b": [1, true, null, "hi\n"], "a": {"k": 3.14}}"""
        val minified = (TextTools.apply(TextTransform.JSON_MINIFY, raw) as TransformResult.Ok).output
        assertToolEq("""{"b":[1,true,null,"hi\n"],"a":{"k":3.14}}""", minified, "json minify")

        val pretty = (TextTools.apply(TextTransform.JSON_PRETTY, minified) as TransformResult.Ok).output
        assertToolEq(
            "{\n  \"b\": [\n    1,\n    true,\n    null,\n    \"hi\\n\"\n  ],\n  \"a\": {\n    \"k\": 3.14\n  }\n}",
            pretty,
            "json pretty",
        )

        assertErr(TextTools.apply(TextTransform.JSON_PRETTY, "{bad json"), "invalid json err")
    }

    fun caseAndTrimLines() {
        assertOk("KAERU OPS", TextTools.apply(TextTransform.UPPER, "Kaeru Ops"), "upper")
        assertOk("kaeru ops", TextTools.apply(TextTransform.LOWER, "Kaeru Ops"), "lower")
        assertOk("one\ntwo\nthree", TextTools.apply(TextTransform.TRIM_LINES, "  one  \n\n\t two\r\n   \nthree  "), "trim lines")
    }
}

fun main() {
    TextToolsTest.base64RoundTripAndErrors()
    TextToolsTest.urlRoundTripAndErrors()
    TextToolsTest.hexRoundTripAndErrors()
    TextToolsTest.sha256KnownVector()
    TextToolsTest.stripTrackersPreservesRealParams()
    TextToolsTest.defangAndRefangRoundTrip()
    TextToolsTest.jsonPrettyMinifyAndErrors()
    TextToolsTest.caseAndTrimLines()
}
