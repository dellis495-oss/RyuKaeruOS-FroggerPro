// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.qr.core

fun main() {
    val key = ByteArray(32) { (it * 7 + 3).toByte() }
    val uri = RecoveryQrCard.format("ryu-shared", slot = 2, keyBytes = key)
    check(uri.startsWith("ryu-luks-recovery://v1?target=ryu-shared&slot=2&key="))
    check(!uri.contains("=" + "&")) // no base32 padding in key param

    val parsed = RecoveryQrCard.parse(uri)
    check(parsed.target == "ryu-shared")
    check(parsed.slot == 2)
    check(parsed.keyBytes.contentEquals(key))
    val keyB32 = RecoveryQrCard.base32EncodeNoPad(key)
    check(parsed.crcHex == RecoveryQrCard.crcHex("ryu-shared", 2, keyB32))

    // Reject bad target, bad slot, corrupted CRC
    check(runCatching { RecoveryQrCard.format("other-vol", 1, key) }.isFailure)
    check(runCatching { RecoveryQrCard.format("ryu-root", 32, key) }.isFailure)
    val badCrc = uri.dropLast(1) + if (uri.last() == '0') '1' else '0'
    check(runCatching { RecoveryQrCard.parse(badCrc) }.isFailure) { "must reject bad CRC" }

    // QrPayloadParser flags recovery URI as RECOVERY with sensitive key field
    val qr = QrPayloadParser.parse(uri)
    check(qr.kind == QrPayloadKind.RECOVERY)
    check(qr.fields.any { it.label == "Recovery Key" && it.sensitive })
    val badQr = QrPayloadParser.parse(badCrc)
    check(badQr.kind == QrPayloadKind.RECOVERY && badQr.risk == QrRiskLevel.HIGH)

    // QrHistoryCodec MUST exclude recovery URIs on both encode and decode
    val recoveryEntry = QrHistoryEntry("r1", 1000L, "QR_CODE", QrPayloadKind.RECOVERY.label, "Rec", uri)
    val normalEntry = QrHistoryEntry("n1", 1001L, "QR_CODE", QrPayloadKind.URL.label, "Site", "https://example.org")
    val encoded = QrHistoryCodec.encode(listOf(recoveryEntry, normalEntry))
    val decoded = QrHistoryCodec.decode(encoded)
    check(decoded == listOf(normalEntry)) { "recovery URI leaked into history: $decoded" }

    // Simulate a pre-existing plaintext history line carrying a recovery URI — decode must drop it too
    val rawB64 = java.util.Base64.getEncoder().encodeToString(uri.toByteArray(Charsets.UTF_8))
    val fmtB64 = java.util.Base64.getEncoder().encodeToString("QR_CODE".toByteArray())
    val kindB64 = java.util.Base64.getEncoder().encodeToString("Plain Text".toByteArray())
    val titleB64 = java.util.Base64.getEncoder().encodeToString("Old".toByteArray())
    val forgedLine = "old\t1\t$fmtB64\t$kindB64\t$titleB64\t$rawB64"
    check(QrHistoryCodec.decode(forgedLine).isEmpty()) { "decode must drop recovery URI" }
}
