// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.qr.core

fun main() {
    // 1. URL tracking-parameter stripping
    val tracked = QrPayloadParser.parse("https://example.com/item?id=42&utm_source=qr&fbclid=abc123&gclid=xyz#top")
    check(tracked.kind == QrPayloadKind.URL)
    check(tracked.cleanUrl == "https://example.com/item?id=42#top") { "got ${tracked.cleanUrl}" }
    check(tracked.strippedTrackers == listOf("utm_source", "fbclid", "gclid"))
    check(tracked.risk == QrRiskLevel.SAFE)

    // 2. Phishing / punycode / credentials / shortener warnings
    val puny = QrPayloadParser.parse("https://xn--pple-43d.com/login")
    check(puny.risk == QrRiskLevel.HIGH)
    check(puny.warnings.any { it.contains("Punycode", ignoreCase = true) })

    val shortener = QrPayloadParser.parse("http://bit.ly/3xyz")
    check(shortener.risk == QrRiskLevel.CAUTION)
    check(shortener.warnings.any { it.contains("HTTP", ignoreCase = true) })
    check(shortener.warnings.any { it.contains("shortener", ignoreCase = true) })

    val creds = QrPayloadParser.parse("https://bank.com@evil.xyz/auth")
    check(creds.risk == QrRiskLevel.HIGH)
    check(creds.warnings.any { it.contains("credentials", ignoreCase = true) })

    // 3. Wi-Fi QR parsing with escaped characters & sensitive password flag
    val wifi = QrPayloadParser.parse("""WIFI:T:WPA;S:Lab\:Net;P:S3cr\;et!;H:true;;""")
    check(wifi.kind == QrPayloadKind.WIFI)
    check(wifi.wifiSsid == "Lab:Net") { "got ${wifi.wifiSsid}" }
    check(wifi.wifiPassword == "S3cr;et!") { "got ${wifi.wifiPassword}" }
    check(wifi.wifiHidden)
    check(wifi.fields.any { it.label == "Password" && it.sensitive })

    val openWifi = QrPayloadParser.parse("WIFI:T:nopass;S:FreeAirport;;")
    check(openWifi.risk == QrRiskLevel.CAUTION)

    // 4. OTP 2FA parsing
    val otp = QrPayloadParser.parse("otpauth://totp/Kaeru:alice@example.com?secret=JBSWY3DPEHPK3PXP&issuer=Kaeru&digits=6&period=30")
    check(otp.kind == QrPayloadKind.OTP)
    check(otp.title == "Kaeru")
    check(otp.fields.any { it.label == "Secret" && it.sensitive })

    // 5. vCard, Crypto, Product barcode
    val vcard = QrPayloadParser.parse("BEGIN:VCARD\nVERSION:3.0\nFN:Ada Lovelace\nEMAIL:ada@example.org\nEND:VCARD")
    check(vcard.kind == QrPayloadKind.CONTACT && vcard.title == "Ada Lovelace")

    val btc = QrPayloadParser.parse("bitcoin:bc1qxy2kgdygjrsqtzq2n0yrf2493p83kkfjhx0wlh?amount=0.01")
    check(btc.kind == QrPayloadKind.CRYPTO && btc.risk == QrRiskLevel.CAUTION)

    val ean = QrPayloadParser.parse("4006381333931", "EAN_13")
    check(ean.kind == QrPayloadKind.PRODUCT)

    // 6. Backslash authority trick and IPv6 literal URLs are flagged HIGH risk
    val backslash = QrPayloadParser.parse("https://google.com\\@evil.example/login")
    check(backslash.kind == QrPayloadKind.URL && backslash.risk == QrRiskLevel.HIGH) { "got ${backslash.risk}" }
    check(backslash.warnings.any { it.contains("backslash", ignoreCase = true) })

    val ipv6 = QrPayloadParser.parse("http://[::1]:8080/admin")
    check(ipv6.kind == QrPayloadKind.URL && ipv6.risk == QrRiskLevel.HIGH) { "got ${ipv6.risk}" }

    // 7. KQR1 air-gap frames parse as AIRGAP with sensitive chunk metadata
    val kqrFrame = "KQR1|0123456789abcdef|1/4|049a7b8a|8bf6f203c112fe84|S1FFMAALcnl1X3ZlYy5iaW4AAABo6B4OFwNrut_3okXpNrBz-CZNWj-zKlzIL_Uz"
    val parsedStream = QrPayloadParser.parse(kqrFrame)
    check(parsedStream.kind == QrPayloadKind.AIRGAP && parsedStream.risk == QrRiskLevel.SAFE)
    check(parsedStream.fields.any { it.label == "Chunk Data" && it.sensitive })
    val badStream = QrPayloadParser.parse("KQR1|0123456789abcdef|1/4|00000000|8bf6f203c112fe84|S1FF")
    check(badStream.kind == QrPayloadKind.AIRGAP && badStream.risk == QrRiskLevel.HIGH)
}
