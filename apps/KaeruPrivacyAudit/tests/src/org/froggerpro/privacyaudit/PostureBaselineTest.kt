// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.privacyaudit

import java.nio.file.Files

fun main() {
    // 1. Build clean Android KPA1 snapshot, verify canonical JSON round-trip
    val clean = PostureBaseline.buildSnapshot(
        dangerousPerms = mapOf("com.example.cam" to listOf("Camera")),
        trackerCounts = emptyMap(),
        appFlags = emptyList(),
        userCaCerts = emptyList(),
        timestampUtc = "2026-12-30T10:00:00Z",
    )
    check(clean.score == 99) { "Expected score 99, got ${clean.score}" }
    val json = PostureBaseline.serialize(clean)
    check("\"format\":\"KPA1\"" in json && "\"platform\":\"android\"" in json)
    check(PostureBaseline.parse(json) == clean) { "KPA1 round-trip mismatch" }

    // 2. Regression diff triggers all required typed drift alerts
    val regressed = PostureBaseline.buildSnapshot(
        dangerousPerms = mapOf("com.example.cam" to listOf("Camera", "Microphone")),
        trackerCounts = mapOf("com.example.ads" to 2),
        appFlags = listOf(AppPostureFlags("com.example.http", cleartext = true, debuggable = true, sideloaded = true)),
        userCaCerts = listOf("abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123456789"),
        timestampUtc = "2026-12-30T11:00:00Z",
    )
    check(regressed.score < clean.score)
    val drift = PostureBaseline.diff(clean, regressed)
    val kinds = drift.alerts.map { it.kind }.toSet()
    for (want in listOf("NEW_DANGEROUS_PERM", "NEW_TRACKER", "NEW_USER_CA", "CLEARTEXT_REGRESSION", "SCORE_DROP")) {
        check(want in kinds) { "Missing expected drift alert $want in $kinds" }
    }
    check(drift.scoreDelta < 0)

    // 3. Atomic 0600 save/load + symlink refusal
    val tmpDir = Files.createTempDirectory("kaeru-privacy-test").toFile()
    try {
        val baseFile = tmpDir.resolve("baseline.kpa1.json")
        PostureBaseline.saveAtomic(baseFile, clean)
        check(PostureBaseline.load(baseFile) == clean)
        val link = tmpDir.resolve("link.json")
        Files.createSymbolicLink(link.toPath(), baseFile.toPath())
        check(runCatching { PostureBaseline.saveAtomic(link, clean) }.isFailure) { "symlink save must fail" }
        check(runCatching { PostureBaseline.load(link) }.isFailure) { "symlink load must fail" }
    } finally {
        tmpDir.deleteRecursively()
    }

    // 4. Encrypted .kcase export round-trip + tamper/wrong-passphrase rejection
    val pw = "strong-privacy-audit-pw".toCharArray()
    val blob = PrivacyCaseBundle.pack("priv-android-01", clean, pw, driftReport = drift, iterations = 10_000)
    val unpacked = PrivacyCaseBundle.unpackAndVerify(blob, "strong-privacy-audit-pw".toCharArray(), iterations = 10_000)
    check(unpacked.caseId == "priv-android-01")
    check("privacy/posture.json" in unpacked.files && "privacy/drift.json" in unpacked.files)
    check(PostureBaseline.parse(String(unpacked.files["privacy/posture.json"]!!)) == clean)
    check(runCatching { PrivacyCaseBundle.unpackAndVerify(blob, "wrong".toCharArray(), iterations = 10_000) }.isFailure)
    val tampered = blob.copyOf().also { it[it.lastIndex] = (it[it.lastIndex].toInt() xor 1).toByte() }
    check(runCatching { PrivacyCaseBundle.unpackAndVerify(tampered, "strong-privacy-audit-pw".toCharArray(), iterations = 10_000) }.isFailure)

    println("ALL KaeruPrivacyAudit PostureBaseline + PrivacyCaseBundle checks passed")
}
