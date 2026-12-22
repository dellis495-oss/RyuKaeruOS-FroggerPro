// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.core

private fun eqT(expected: Any?, actual: Any?, msg: String) {
    if (expected != actual) throw AssertionError("$msg: expected=$expected actual=$actual")
}

private fun okT(cond: Boolean, msg: String) {
    if (!cond) throw AssertionError(msg)
}

object CliToolsTest {
    fun calcArithmeticAndProgrammer() {
        val r1 = CliTools.calc("2 + 3 * 4").getOrThrow()
        eqT(14L, r1.intValue, "precedence")
        eqT("14", r1.dec, "dec")
        eqT("0xE", r1.hex, "hex")
        eqT("0b1110", r1.bin, "bin")

        val r2 = CliTools.calc("(2 + 3) * 4").getOrThrow()
        eqT(20L, r2.intValue, "parens")

        val r3 = CliTools.calc("0xff + 0b1010").getOrThrow()
        eqT(265L, r3.intValue, "hex + bin")
        eqT("0x109", r3.hex, "hex out")
        eqT("0b100001001", r3.bin, "bin out")

        val r4 = CliTools.calc("2 ^ 3 ^ 2").getOrThrow()
        eqT(512L, r4.intValue, "right-assoc power")

        val r5 = CliTools.calc("10 % 3").getOrThrow()
        eqT(1L, r5.intValue, "modulo")

        val r6 = CliTools.calc("10 / 4").getOrThrow()
        eqT(null, r6.intValue, "fractional")
        eqT("2.5", r6.dec, "fractional dec")

        val r7 = CliTools.calc("(1 << 8) | 0x0f").getOrThrow()
        eqT(271L, r7.intValue, "bitwise shift and or")

        val r8 = CliTools.calc("0xFF & 0x0F").getOrThrow()
        eqT(15L, r8.intValue, "bitwise and")

        val r9 = CliTools.calc("-5 + 2").getOrThrow()
        eqT(-3L, r9.intValue, "unary minus")
        eqT("-0x3", r9.hex, "negative hex")
        eqT("-0b11", r9.bin, "negative bin")

        val r10 = CliTools.calc("sqrt(81)").getOrThrow()
        eqT(9L, r10.intValue, "sqrt")

        okT(CliTools.calc("1 / 0").isFailure, "div by zero")
        okT(CliTools.calc("(1 + 2").isFailure, "unclosed paren")
        okT(CliTools.calc("").isFailure, "empty expr")
    }

    fun encodings() {
        eqT("a2FlcnUgb3M=", CliTools.base64Encode("kaeru os"), "b64 enc")
        eqT("kaeru os", CliTools.base64Decode("a2FlcnUgb3M=").getOrThrow(), "b64 dec")
        eqT("kaeru os", CliTools.base64Decode("a2FlcnUgb3M").getOrThrow(), "b64 dec unpadded")
        okT(CliTools.base64Decode("!@#").isFailure, "b64 bad")

        eqT("hello%20world%2F%3F", CliTools.urlEncode("hello world/?"), "url enc")
        eqT("hello world/?", CliTools.urlDecode("hello%20world%2F%3F").getOrThrow(), "url dec")

        eqT("6b61657275", CliTools.hexEncode("kaeru"), "hex enc")
        eqT("kaeru", CliTools.hexDecode("6b61657275").getOrThrow(), "hex dec")
        eqT("kaeru", CliTools.hexDecode("0x6B:61:65:72:75").getOrThrow(), "hex dec formatted")
        okT(CliTools.hexDecode("abc").isFailure, "hex odd length")
        okT(CliTools.hexDecode("zz").isFailure, "hex invalid chars")
    }

    fun hashes() {
        eqT(
            "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824",
            CliTools.sha256("hello"),
            "sha256 hello",
        )
        eqT(
            "5d41402abc4b2a76b9719d911017c592",
            CliTools.md5("hello"),
            "md5 hello",
        )
    }

    fun uuidAndPassword() {
        val u1 = CliTools.uuid()
        val u2 = CliTools.uuid()
        val uuidRe = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$")
        okT(uuidRe.matches(u1), "uuid v4 format: $u1")
        okT(u1 != u2, "uuids distinct")

        val p20 = CliTools.password()
        eqT(20, p20.length, "default pass len")
        okT(p20.any { it.isUpperCase() }, "pass has upper")
        okT(p20.any { it.isLowerCase() }, "pass has lower")
        okT(p20.any { it.isDigit() }, "pass has digit")
        okT(p20.any { !it.isLetterOrDigit() }, "pass has symbol")

        eqT(8, CliTools.password(2).length, "min pass len clamped")
        eqT(32, CliTools.password(32).length, "custom pass len")
        eqT(128, CliTools.password(500).length, "max pass len clamped")
    }

    fun defangAndRefang() {
        val raw = "https://evil.example.com/path user@evil.example.com http://1.2.3.4"
        val defanged = CliTools.defang(raw)
        eqT("hxxps://evil[.]example[.]com/path user[@]evil[.]example[.]com hxxp://1[.]2[.]3[.]4", defanged, "defang")
        eqT(defanged, CliTools.defang(defanged), "defang idempotent")
        eqT(raw, CliTools.refang(defanged), "refang roundtrip")
        eqT("http://a.b.c/x", CliTools.refang("hxxp[://]a(.)b{.}c/x"), "refang variants")
    }

    fun cidrCalculator() {
        val c24 = CliTools.cidr("192.168.1.42/24").getOrThrow()
        eqT("192.168.1.0", c24.network, "/24 network")
        eqT("192.168.1.255", c24.broadcast, "/24 broadcast")
        eqT("255.255.255.0", c24.netmask, "/24 mask")
        eqT("0.0.0.255", c24.wildcard, "/24 wildcard")
        eqT("192.168.1.1", c24.firstUsable, "/24 first")
        eqT("192.168.1.254", c24.lastUsable, "/24 last")
        eqT(254L, c24.usableHosts, "/24 hosts")
        eqT(256L, c24.totalAddresses, "/24 total")

        val c32 = CliTools.cidr("10.0.0.5/32").getOrThrow()
        eqT(1L, c32.usableHosts, "/32 hosts")
        eqT("10.0.0.5", c32.firstUsable, "/32 first")
        eqT("10.0.0.5", c32.lastUsable, "/32 last")

        val c31 = CliTools.cidr("10.0.0.4/31").getOrThrow()
        eqT(2L, c31.usableHosts, "/31 RFC3021 hosts")
        eqT("10.0.0.4", c31.firstUsable, "/31 first")
        eqT("10.0.0.5", c31.lastUsable, "/31 last")

        val c0 = CliTools.cidr("0.0.0.0/0").getOrThrow()
        eqT("0.0.0.0", c0.netmask, "/0 mask")
        eqT("255.255.255.255", c0.broadcast, "/0 broadcast")

        okT(CliTools.cidr("192.168.1.1").isFailure, "missing prefix")
        okT(CliTools.cidr("192.168.1.1/33").isFailure, "prefix > 32")
        okT(CliTools.cidr("999.1.1.1/24").isFailure, "octet > 255")
    }
}

fun main() {
    CliToolsTest.calcArithmeticAndProgrammer()
    CliToolsTest.encodings()
    CliToolsTest.hashes()
    CliToolsTest.uuidAndPassword()
    CliToolsTest.defangAndRefang()
    CliToolsTest.cidrCalculator()
}
