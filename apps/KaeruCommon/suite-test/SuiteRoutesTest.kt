// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.common

private fun <T> eq(actual: T, expected: T, what: String) {
    check(actual == expected) { "$what: expected <$expected> but was <$actual>" }
}

private fun apps(raw: String, self: SuiteApp? = null) = SuiteRoutes.routesFor(raw, self).map { it.app }

fun main() {
    val kinds = mapOf(
        "" to SuiteKind.EMPTY,
        "  \n" to SuiteKind.EMPTY,
        "https://example.com/a?b=1" to SuiteKind.URL,
        "HTTP://EXAMPLE.COM" to SuiteKind.URL,
        "otpauth://totp/Kaeru:ops?secret=JBSWY3DPEHPK3PXP&issuer=Kaeru" to SuiteKind.OTPAUTH,
        "https://a.com and more" to SuiteKind.TEXT,
        "javascript:alert(1)" to SuiteKind.TEXT,
        "192.168.1.1" to SuiteKind.IPV4,
        "256.1.1.1" to SuiteKind.TEXT,
        "10.0.0.0/8" to SuiteKind.CIDR,
        "10.0.0.0/33" to SuiteKind.TEXT,
        "fe80::1%wlan0" to SuiteKind.IPV6,
        "2001:db8::1" to SuiteKind.IPV6,
        "12:30" to SuiteKind.TEXT,
        "aa:bb:cc:dd:ee:ff" to SuiteKind.MAC,
        "a@b.co" to SuiteKind.EMAIL,
        "d41d8cd98f00b204e9800998ecf8427e" to SuiteKind.HASH,
        "deadbeef" to SuiteKind.TEXT,
        "example.com" to SuiteKind.DOMAIN,
        "sub.example.co.uk" to SuiteKind.DOMAIN,
        "org.froggerpro.osint" to SuiteKind.PACKAGE,
        "com.example.my_app" to SuiteKind.PACKAGE,
        "hello world" to SuiteKind.TEXT,
    )
    for ((raw, kind) in kinds) eq(SuiteRoutes.classify(raw), kind, "classify($raw)")

    eq(SuiteRoutes.hostOf("https://user:pw@Example.com:8443/x?y#z"), "Example.com", "host with port and login")
    eq(SuiteRoutes.hostOf("http://[2001:db8::1]:80/"), "2001:db8::1", "bracketed IPv6")
    eq(SuiteRoutes.hostOf("https://good.com\\@evil.com/"), "good.com", "backslash ends the authority")
    eq(SuiteRoutes.hostOf("https://localhost/"), null, "bare name is not offered")
    eq(SuiteRoutes.hostOf("example.com."), "example.com", "root dot")
    eq(SuiteRoutes.hostOf("a@b.co"), null, "email")

    // An app never offers itself, in either build.
    for (app in SuiteApp.entries) {
        for (sample in kinds.keys) check(app !in apps(sample, app)) { "$app offers itself for $sample" }
        eq(SuiteApp.fromPackage(app.pkg), app, "rom id")
        eq(SuiteApp.fromPackage(app.pkg + SuiteApp.SUFFIX), app, "standalone id")
    }
    eq(SuiteApp.fromPackage("com.evil.app"), null, "foreign package")

    eq(apps(""), emptyList(), "nothing to send")
    eq(apps("org.froggerpro.osint").first(), SuiteApp.PRIVACY, "packages go to the auditor first")
    check(SuiteApp.RECON in apps("192.168.1.1"))
    check(SuiteApp.NET in apps("192.168.1.1"))
    check(SuiteApp.NET in apps("10.0.0.0/8"))
    check(SuiteApp.NET in apps("2001:db8::1"))
    check(SuiteApp.NET !in apps("hello world"))
    check(SuiteApp.NOTES in apps("hello world"))
    check(SuiteApp.DROP in apps("hello world"))
    val otp = "otpauth://totp/Kaeru:ops?secret=JBSWY3DPEHPK3PXP&issuer=Kaeru"
    eq(apps(otp).first(), SuiteApp.PASS, "otpauth routes to KaeruPass first")
    check(SuiteApp.OSINT !in apps(otp))
    check(SuiteApp.ASSISTANT !in apps(otp))
    check(SuiteApp.PASS !in apps(otp, SuiteApp.PASS))
    check(SuiteApp.RECON !in apps("hello world"))
    check(SuiteApp.RYUHEART !in apps("hello world"))
    eq(
        SuiteRoutes.routesFor("https://example.com:8443/x").single { it.app == SuiteApp.RECON }.payload,
        "example.com", "network tools get the host only",
    )

    // Without a Recon app RyuHeart checks ports itself, and still offers its general target action.
    val noRecon = SuiteRoutes.routesFor("https://example.com:8443/x", hasRecon = false)
    check(noRecon.none { it.app == SuiteApp.RECON })
    eq(
        noRecon.single { it.action == "Check ports and banners" },
        SuiteRoute(SuiteApp.RYUHEART, "Check ports and banners", "example.com", SuiteRoutes.TAB_PORTS), "ports in RyuHeart",
    )
    check(noRecon.any { it.app == SuiteApp.RYUHEART && it.action == "Use as target" && it.tab == null })
    check(SuiteRoutes.routesFor("example.com", SuiteApp.RYUHEART, hasRecon = false).none { it.app == SuiteApp.RYUHEART })
    check(SuiteRoutes.routesFor("hello world", hasRecon = false).none { it.tab != null })

    check(SuiteApp.GLYPH in apps("HELLO"))
    check(SuiteApp.GLYPH !in apps("A".repeat(33)))
    check(SuiteApp.GLYPH !in apps("caf\u00e9 time"))
    check(SuiteApp.QR !in apps("x".repeat(SuiteRoutes.MAX_QR + 1)))
    check(SuiteRoutes.routesFor("x ".repeat(20_000)).all { it.payload.length <= SuiteRoutes.MAX_TEXT })

    eq(ChartText.series(emptyList()), "Chart, no data yet", "empty series")
    eq(ChartText.series(listOf(-70f, -50.5f, -60f)), "Chart, 3 readings, latest -60, lowest -70, highest -50.5", "series")
    check("hidden on channel 6, -40 dBm" in ChartText.spectrum(listOf(Triple("", 6f, -40), Triple("a", 1f, -80))))
    eq(ChartText.radar(4, 1), "Radar plot, 4 detected, 1 highlighted", "radar")
}
