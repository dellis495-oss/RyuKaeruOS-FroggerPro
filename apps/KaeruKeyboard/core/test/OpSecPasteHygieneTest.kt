// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.keyboard.core

fun main() {
    // 1. URL tracker stripping
    val dirtyUrl = "https://example.org/post?id=42&utm_source=news&utm_campaign=fall&fbclid=abc&gclid=xyz&mc_eid=m1&igshid=ig&si=s1&ref_src=tw#top"
    val (cleanUrl, removed) = OpSecPasteHygiene.stripTrackersWithCount(dirtyUrl)
    check(cleanUrl == "https://example.org/post?id=42#top") { "unexpected clean URL: $cleanUrl" }
    check(removed == 8) { "expected 8 trackers removed, got $removed" }

    // Clean URL untouched
    val safeUrl = "https://example.org/docs?page=2&lang=en"
    val (keptUrl, keptRemoved) = OpSecPasteHygiene.stripTrackersWithCount(safeUrl)
    check(keptUrl == safeUrl && keptRemoved == 0) { "safe URL altered: $keptUrl" }

    // URL embedded in prose preserves trailing punctuation
    val prose = "See (https://example.org/a?utm_medium=email&fbclid=1)."
    val (cleanProse, proseRemoved) = OpSecPasteHygiene.stripTrackersWithCount(prose)
    check(cleanProse == "See (https://example.org/a)." && proseRemoved == 2) { "prose mismatch: $cleanProse" }

    // 2. Zero-width & bidi homograph detection + stripping
    val evil = "pay\u200Bpal\u202Etxt.exe\u2066!\u2069\u200D"
    val report = OpSecPasteHygiene.detectHiddenChars(evil)
    check(report.hasWarnings) { "expected warnings" }
    check(report.zeroWidthCount == 2) { "expected 2 zero-width, got ${report.zeroWidthCount}" }
    check(report.bidiCount == 3) { "expected 3 bidi, got ${report.bidiCount}" }
    check(report.totalCount == 5) { "expected 5 total, got ${report.totalCount}" }
    check(OpSecPasteHygiene.stripHiddenChars(evil) == "paypaltxt.exe!") { "strip mismatch" }

    // 3. Combined inspectAndSanitize strips hidden chars AND trackers in one pass
    val combo = "https://safe.example/\u200Bpath?utm_source=x&ok=1\u202E"
    val res = OpSecPasteHygiene.inspectAndSanitize(combo)
    check(res.changed) { "expected changed=true" }
    check(res.trackersRemoved == 1) { "expected 1 tracker removed" }
    check(res.hiddenReport.totalCount == 2) { "expected 2 hidden chars" }
    check(res.sanitized == "https://safe.example/path?ok=1") { "unexpected sanitized: ${res.sanitized}" }

    // Clean text produces zero warnings
    val cleanRes = OpSecPasteHygiene.inspectAndSanitize("hello world")
    check(!cleanRes.changed && cleanRes.sanitized == "hello world") { "clean text altered" }

    // 4. Deterministic Diceware passphrase (no clipboard persistence)
    var step = 0
    val phrase = OpSecPasteHygiene.generateDiceware(words = 5, separator = "-") { bound ->
        (step++ * 7) % bound
    }
    check(phrase.kind == SecretKind.PASSPHRASE) { "expected PASSPHRASE kind" }
    check(phrase.value.split("-").size == 5) { "expected 5 words: ${phrase.value}" }
    check(phrase.entropyBits == 40.0) { "expected 40 bits entropy, got ${phrase.entropyBits}" }
}
