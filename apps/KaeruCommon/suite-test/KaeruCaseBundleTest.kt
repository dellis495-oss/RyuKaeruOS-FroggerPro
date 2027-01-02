// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.common

import java.nio.charset.StandardCharsets

fun main() {
    val pw = "kaeru-common-kcase-pass".toCharArray()
    val payload = """{"ok":true,"note":"Ryū"}""".toByteArray(StandardCharsets.UTF_8)

    // 1. Round-trip with every canonical kind (incl. note & mbtiles_ref)
    for (kind in listOf("recon_baseline", "sdr_capture", "camera_receipt", "voice_note", "osint", "note", "mbtiles_ref")) {
        val blob = KaeruCaseBundle.pack(
            caseId = "case-$kind",
            createdAt = "2026-12-31T00:00:00Z",
            origin = "android-test",
            inputs = listOf(KaeruCaseBundle.CaseBundleInput(kind, "items/$kind.json", payload, lat = 37.7, lon = -122.4)),
            passphrase = pw,
            iterations = 1_000,
        )
        check(blob.copyOfRange(0, 8).contentEquals(KaeruCaseBundle.MAGIC))
        val unpacked = KaeruCaseBundle.unpackAndVerify(blob, pw, iterations = 1_000)
        check(unpacked.manifest.caseId == "case-$kind")
        check(unpacked.manifest.items.single().kind == kind)
        check(unpacked.files["items/$kind.json"]!!.contentEquals(payload))
    }

    // 2. Numeric created_at from Python accepted
    val numManifest = KaeruCaseBundle.decodeManifest(
        """{"case_id":"py-num","created_at":1798664400,"origin":"linux","items":[]}""",
    )
    check(numManifest.createdAt == "1798664400")

    // 3. Fail-closed checks: wrong passphrase, tamper, traversal, duplicate, manifest overwrite, unknown kind
    val sample = KaeruCaseBundle.pack(
        caseId = "sec-check",
        origin = "android",
        inputs = listOf(KaeruCaseBundle.CaseBundleInput("osint", "osint/a.json", payload)),
        passphrase = pw,
        iterations = 1_000,
    )
    check(runCatching { KaeruCaseBundle.unpackAndVerify(sample, "wrong".toCharArray(), 1_000) }.isFailure)
    val bad = sample.copyOf().also { it[it.lastIndex] = (it[it.lastIndex].toInt() xor 0xFF).toByte() }
    check(runCatching { KaeruCaseBundle.unpackAndVerify(bad, pw, 1_000) }.isFailure)
    check(runCatching { KaeruCaseBundle.pack("c", origin = "a", inputs = listOf(KaeruCaseBundle.CaseBundleInput("osint", "manifest.json", payload)), passphrase = pw, iterations = 1_000) }.isFailure)
    check(runCatching { KaeruCaseBundle.pack("c", origin = "a", inputs = listOf(KaeruCaseBundle.CaseBundleInput("osint", "../escape.txt", payload)), passphrase = pw, iterations = 1_000) }.isFailure)
    check(runCatching { KaeruCaseBundle.pack("c", origin = "a", inputs = listOf(KaeruCaseBundle.CaseBundleInput("osint", "a.txt", payload), KaeruCaseBundle.CaseBundleInput("osint", "a.txt", payload)), passphrase = pw, iterations = 1_000) }.isFailure)
    check(runCatching { KaeruCaseBundle.pack("c", origin = "a", inputs = listOf(KaeruCaseBundle.CaseBundleInput("unknown_kind", "a.txt", payload)), passphrase = pw, iterations = 1_000) }.isFailure)

    println("ALL KaeruCaseBundle checks passed")
}
