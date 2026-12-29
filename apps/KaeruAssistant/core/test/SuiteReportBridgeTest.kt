// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.assistant.core

fun main() {
    // 1. KaeruRecon JSON detection + redaction + prompt
    val reconJson = """
        {
          "version": 1,
          "site": "home-lab",
          "wifi": [
            {"bssid": "AA:BB:CC:DD:EE:FF", "ssid": "CorpNet", "security": "WPA2"},
            {"bssid": "11:22:33:44:55:66", "ssid": "CorpNet", "security": "Open"}
          ],
          "ble": [
            {"address": "DE:AD:BE:EF:00:01", "name": "TrackerTag", "seenCount": 4}
          ],
          "alerts": [
            {"type": "downgrade", "detail": "evil twin detected"}
          ]
        }
    """.trimIndent()
    val parsedRecon = SuiteReportBridge.parse(reconJson)
    check(parsedRecon.source == SuiteReportSource.RECON) { "expected RECON, got ${parsedRecon.source}" }
    check(parsedRecon.findingCount >= 4) { "expected >=4 JSON items, got ${parsedRecon.findingCount}" }
    check(parsedRecon.highSeverityCount > 0) { "expected flagged alerts" }
    check(!parsedRecon.redactedExcerpt.contains("AA:BB:CC:DD:EE:FF")) { "BSSID MAC must be redacted" }
    check(!parsedRecon.redactedExcerpt.contains("DE:AD:BE:EF:00:01")) { "BLE MAC must be redacted" }
    check(parsedRecon.redactedExcerpt.contains("<redacted-mac>")) { "expected <redacted-mac>" }

    val prompt = SuiteReportBridge.buildPrompt(parsedRecon)
    check(prompt.contains("KaeruRecon"))
    check(prompt.contains("Top 3 concrete risks"))
    check(!prompt.contains("AA:BB:CC:DD:EE:FF"))

    // 2. KaeruPrivacyAudit detection
    val privacyTxt = """
        Privacy Posture Audit
        - HIGH: Newly granted mic permission on background app
        - WARN: Sensor escalation detected in last 24h
    """.trimIndent()
    val parsedPriv = SuiteReportBridge.parse(privacyTxt)
    check(parsedPriv.source == SuiteReportSource.PRIVACY_AUDIT)
    check(parsedPriv.highSeverityCount == 2)
    check(parsedPriv.highlights.size >= 2)

    // 3. KaeruOSINT detection + email/IP redaction
    val osintTxt = """
        OSINT RDAP Summary
        - contact: admin@example.org
        - dns host: 203.0.113.42
        - subdomain: dev.example.org
    """.trimIndent()
    val parsedOsint = SuiteReportBridge.parse(osintTxt)
    check(parsedOsint.source == SuiteReportSource.OSINT)
    check(!parsedOsint.redactedExcerpt.contains("admin@example.org"))
    check(!parsedOsint.redactedExcerpt.contains("203.0.113.42"))

    // 4. RyuHeart detection + secret redaction
    val ryuTxt = "RyuHeart security mode: hardened, chroot ready, api_key=supersecret123456"
    val parsedRyu = SuiteReportBridge.parse(ryuTxt)
    check(parsedRyu.source == SuiteReportSource.RYUHEART)
    check(!parsedRyu.redactedExcerpt.contains("supersecret123456"))

    // 5. Custom focus question preserved
    val custom = SuiteReportBridge.redactAndPrompt(reconJson, focusQuestion = "Are any rogue APs present?")
    check(custom.contains("Priority question: Are any rogue APs present?"))
}
