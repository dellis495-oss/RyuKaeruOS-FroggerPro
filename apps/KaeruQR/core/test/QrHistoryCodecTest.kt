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
}
