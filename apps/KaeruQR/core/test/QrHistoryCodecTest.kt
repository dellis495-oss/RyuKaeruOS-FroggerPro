// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.qr.core

fun main() {
    val entries = listOf(
        QrHistoryEntry("1", 1797346800000L, "QR_CODE", "URL", "example.com", "https://example.com/?a=1\nb=2"),
        QrHistoryEntry("2", 1797346900000L, "EAN_13", "PRODUCT", "Barcode", "4006381333931"),
    )
    val encoded = QrHistoryCodec.encode(entries)
    val decoded = QrHistoryCodec.decode(encoded)
    check(decoded == entries) { "roundtrip mismatch: $decoded" }
    check(QrHistoryCodec.decode("corrupt\tline").isEmpty())

    // Wi-Fi builder -> parser roundtrip with special chars
    val builtWifi = QrHistoryCodec.buildWifiQr("My:Net;1", "p\\a:s;s", "WPA2", hidden = true)
    val parsedWifi = QrPayloadParser.parse(builtWifi)
    check(parsedWifi.wifiSsid == "My:Net;1")
    check(parsedWifi.wifiPassword == "p\\a:s;s")
    check(parsedWifi.wifiHidden)

    // vCard builder -> parser roundtrip
    val builtCard = QrHistoryCodec.buildVCardQr("Kaeru Ops", "+15550100", "ops@example.org", "ReapinOnline")
    val parsedCard = QrPayloadParser.parse(builtCard)
    check(parsedCard.kind == QrPayloadKind.CONTACT && parsedCard.title == "Kaeru Ops")

    // Field injection prevention in QR builders
    val injectedCard = QrHistoryCodec.buildVCardQr("Alice\r\nTEL:999", "+1", "a@b.c")
    check(injectedCard.lines().none { it.trim() == "TEL:999" } && !injectedCard.contains("\r") && !injectedCard.contains("\nTEL:999")) { "vCard injection: $injectedCard" }
    val injectedMail = QrHistoryCodec.buildEmailQr("a@b.c?bcc=evil@x.y&x=1", "Hi", "Body")
    check(!injectedMail.contains("bcc=")) { "mailto injection: $injectedMail" }
    val injectedSms = QrHistoryCodec.buildSmsQr("123:456\r\n789", "hi")
    check(injectedSms == "SMSTO:123456789:hi") { "sms injection: $injectedSms" }

    // KQR1 air-gap frames are excluded from persistent history on both encode and decode
    val kqrFrame = "KQR1|0123456789abcdef|1/1|049a7b8a|8bf6f203c112fe84|S1FF"
    val mixed = entries + QrHistoryEntry("3", 1797347000000L, "QR_CODE", "Air-Gap Stream", "Chunk", kqrFrame)
    val encMixed = QrHistoryCodec.encode(mixed)
    check(!encMixed.contains("KQR1")) { "KQR1 must never persist in history" }
    check(QrHistoryCodec.decode(encMixed).size == 2)
}
